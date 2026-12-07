package com.starryskyehk.flashgauge.engine

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.StatFs
import android.provider.DocumentsContract
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import androidx.documentfile.provider.DocumentFile
import com.starryskyehk.flashgauge.model.SyncPolicy
import java.io.Closeable
import java.io.File
import java.io.FileDescriptor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.util.concurrent.atomic.AtomicBoolean

sealed class StorageIOException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class OpenFailed(path: String, detail: String, cause: Throwable? = null) :
        StorageIOException("无法打开文件 $path：$detail", cause)

    class IoFailed(operation: String, detail: String, cause: Throwable? = null) :
        StorageIOException("文件 $operation 失败：$detail", cause)

    class InsufficientSpace(requiredBytes: Long, availableBytes: Long) :
        StorageIOException(
            "可用空间不足：需要 ${String.format("%.2f GB", requiredBytes / 1e9)}，" +
                "当前安全可用空间为 ${String.format("%.2f GB", availableBytes / 1e9)}"
        )

    class ReadOnlyVolume :
        StorageIOException("目标存储卷为只读文件系统（例如原生 NTFS 或写保护 SD 卡），无法执行写入测试")

    class InvalidConfiguration(reason: String) :
        StorageIOException("测试参数无效：$reason")

    class Cancelled :
        StorageIOException("测试已取消")
}

class CancellationToken {
    private val cancelled = AtomicBoolean(false)

    fun cancel() {
        cancelled.set(true)
    }

    val isCancelled: Boolean
        get() = cancelled.get()
}

class SplitMix64(seed: Long = 0x9E3779B97F4A7C15uL.toLong()) {
    private var state: Long = if (seed == 0L) 0x9E3779B97F4A7C15uL.toLong() else seed

    fun next(): Long {
        state += 0x9E3779B97F4A7C15uL.toLong()
        var z = state
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L // 0xBF58476D1CE4E5B9
        z = (z xor (z ushr 27)) * -0x6b2fb644eccefe15L // 0x94D049BB133111EB
        return z xor (z ushr 31)
    }

    fun nextInt(upperBound: Int): Int {
        if (upperBound <= 1) return 0
        val u = next() ushr 1
        return (u % upperBound.toLong()).toInt()
    }
}

class AlignedDirectBuffer(requestedBytes: Int) {
    val byteCount: Int = requestedBytes.coerceAtLeast(4096)
    val buffer: ByteBuffer = ByteBuffer.allocateDirect(byteCount).order(ByteOrder.LITTLE_ENDIAN)

    fun fillHighEntropy(seed: Long) {
        val prng = SplitMix64(seed)
        buffer.clear()
        val longCount = byteCount / 8
        for (i in 0 until longCount) {
            buffer.putLong(i * 8, prng.next())
        }
        val remStart = longCount * 8
        if (remStart < byteCount) {
            var v = prng.next()
            for (j in remStart until byteCount) {
                buffer.put(j, (v and 0xFFL).toByte())
                v = v ushr 8
            }
        }
        buffer.clear()
    }

    /** Stamp unique 64-bit salt into every 4KB page so F2FS/UFS/SSD compression & dedup cannot inflate scores. */
    fun stampPageSalts(baseCounter: Long) {
        val stride = 4096
        var page = 0
        while (page * stride + 8 <= byteCount) {
            val value = baseCounter + page.toLong() * 0x9E3779B97F4A7C15uL.toLong()
            buffer.putLong(page * stride, value)
            page++
        }
    }

    fun view(count: Int): ByteBuffer {
        val dup = buffer.duplicate()
        dup.position(0)
        dup.limit(count.coerceIn(0, byteCount))
        return dup
    }
}

enum class FileOpenMode {
    WRITE_CREATE_TRUNCATE,
    READ_ONLY,
    READ_WRITE
}

interface NativeFileHandle : Closeable {
    val byteSize: Long
    fun writeChunk(buffer: AlignedDirectBuffer, count: Int)
    fun readChunk(buffer: AlignedDirectBuffer, count: Int): Int
    fun pwriteChunk(buffer: AlignedDirectBuffer, count: Int, offset: Long)
    fun preadChunk(buffer: AlignedDirectBuffer, count: Int, offset: Long): Int
    fun sync(policy: SyncPolicy)
    fun duplicateForWorker(mode: FileOpenMode, syncPolicy: SyncPolicy): NativeFileHandle
}

interface StorageBackend {
    val isInternal: Boolean
    val displayName: String
    fun capacityInfo(): Pair<Long, Long>
    fun fileSystemType(): String
    fun probeWritable(): Boolean
    fun prepareTempDir()
    fun cleanupTempDir()
    fun openFile(name: String, mode: FileOpenMode, syncPolicy: SyncPolicy): NativeFileHandle
    fun deleteFile(name: String)
    fun findLargestReadableFile(minBytes: Long): NativeFileHandle?
}

object StorageIOUtil {
    const val TEMP_DIR_NAME = ".FlashGaugeTemp"

    val isAndroidRuntime: Boolean by lazy {
        val vm = System.getProperty("java.vm.name") ?: ""
        vm.contains("Dalvik", ignoreCase = true)
    }

    fun monotonicNanos(): Long = System.nanoTime()

    fun checkCancel(token: CancellationToken) {
        if (token.isCancelled || Thread.currentThread().isInterrupted) {
            throw StorageIOException.Cancelled()
        }
    }

    fun sleepInterruptibly(seconds: Double, token: CancellationToken) {
        val endNs = monotonicNanos() + (seconds * 1_000_000_000.0).toLong()
        while (monotonicNanos() < endNs) {
            checkCancel(token)
            try {
                Thread.sleep(50L)
            } catch (e: InterruptedException) {
                throw StorageIOException.Cancelled()
            }
        }
    }

    fun preallocateOrWriteFile(
        backend: StorageBackend,
        name: String,
        byteCount: Long,
        chunkSize: Int = 1024 * 1024,
        syncPolicy: SyncPolicy = SyncPolicy.FDATASYNC_END,
        seed: Long = 0xCAFEBABE12345678uL.toLong(),
        token: CancellationToken
    ) {
        val safeChunk = chunkSize.coerceAtLeast(4096)
        val buf = AlignedDirectBuffer(safeChunk)
        buf.fillHighEntropy(seed)

        backend.openFile(name, FileOpenMode.WRITE_CREATE_TRUNCATE, syncPolicy).use { handle ->
            var remaining = byteCount
            var counter = 1L
            while (remaining > 0) {
                checkCancel(token)
                val toWrite = minOf(safeChunk.toLong(), remaining).toInt()
                buf.stampPageSalts(counter)
                handle.writeChunk(buf, toWrite)
                remaining -= toWrite
                counter++
            }
            handle.sync(syncPolicy)
        }
    }
}

class LocalStorageBackend(
    private val rootDir: File,
    override val isInternal: Boolean = true,
    override val displayName: String = "手机内置存储"
) : StorageBackend {

    private val tempDir: File get() = File(rootDir, StorageIOUtil.TEMP_DIR_NAME)

    override fun capacityInfo(): Pair<Long, Long> {
        if (StorageIOUtil.isAndroidRuntime) {
            try {
                val stat = StatFs(rootDir.absolutePath)
                return stat.totalBytes to stat.availableBytes
            } catch (_: Throwable) {
            }
        }
        val total = rootDir.totalSpace
        val avail = rootDir.usableSpace
        return total to avail
    }

    override fun fileSystemType(): String {
        val path = rootDir.absolutePath
        try {
            val mounts = File("/proc/mounts")
            if (mounts.exists() && mounts.canRead()) {
                var bestMountLen = -1
                var bestFs = ""
                mounts.forEachLine { line ->
                    val parts = line.split(' ')
                    if (parts.size >= 3) {
                        val mp = parts[1]
                        val fs = parts[2]
                        if (path.startsWith(mp) && mp.length > bestMountLen) {
                            bestMountLen = mp.length
                            bestFs = fs
                        }
                    }
                }
                if (bestFs.isNotBlank()) {
                    return normalizeFsName(bestFs)
                }
            }
        } catch (_: Throwable) {
        }
        return if (isInternal) "F2FS / EXT4" else "exFAT / FAT32"
    }

    override fun probeWritable(): Boolean {
        return try {
            if (!rootDir.exists()) rootDir.mkdirs()
            val probe = File(rootDir, ".fg_probe_${System.nanoTime()}")
            val ok = probe.createNewFile()
            probe.delete()
            ok
        } catch (_: Throwable) {
            false
        }
    }

    override fun prepareTempDir() {
        if (!tempDir.exists()) {
            tempDir.mkdirs()
        }
    }

    override fun cleanupTempDir() {
        if (tempDir.exists()) {
            tempDir.deleteRecursively()
        }
    }

    override fun openFile(name: String, mode: FileOpenMode, syncPolicy: SyncPolicy): NativeFileHandle {
        prepareTempDir()
        val file = resolveFile(name)
        file.parentFile?.mkdirs()
        return if (StorageIOUtil.isAndroidRuntime) {
            AndroidOsFileHandle.openPath(file, mode, syncPolicy)
        } else {
            JvmChannelFileHandle.openPath(file, mode, syncPolicy)
        }
    }

    override fun deleteFile(name: String) {
        val file = resolveFile(name)
        if (file.exists()) {
            if (file.isDirectory) file.deleteRecursively() else file.delete()
        }
    }

    override fun findLargestReadableFile(minBytes: Long): NativeFileHandle? {
        var best: File? = null
        var bestSize = minBytes - 1
        var visited = 0
        val stack = ArrayDeque<File>()
        stack.add(rootDir)
        while (stack.isNotEmpty() && visited < 400) {
            val cur = stack.removeFirst()
            val list = cur.listFiles() ?: continue
            for (item in list) {
                visited++
                if (item.name.startsWith(".")) continue
                if (item.isDirectory) {
                    stack.add(item)
                } else if (item.isFile && item.canRead() && item.length() > bestSize) {
                    bestSize = item.length()
                    best = item
                }
            }
        }
        val chosen = best ?: return null
        return if (StorageIOUtil.isAndroidRuntime) {
            AndroidOsFileHandle.openPath(chosen, FileOpenMode.READ_ONLY, SyncPolicy.NONE)
        } else {
            JvmChannelFileHandle.openPath(chosen, FileOpenMode.READ_ONLY, SyncPolicy.NONE)
        }
    }

    private fun resolveFile(name: String): File {
        return File(tempDir, name)
    }

    companion object {
        fun normalizeFsName(raw: String): String {
            return when (raw.lowercase()) {
                "f2fs" -> "F2FS"
                "ext4" -> "EXT4"
                "fuse", "sdcardfs" -> "F2FS / FUSE"
                "exfat" -> "exFAT"
                "vfat", "msdos", "fat32" -> "FAT32 / vFAT"
                "ntfs", "ntfs3" -> "NTFS"
                else -> raw.uppercase()
            }
        }
    }
}

private class AndroidOsFileHandle(
    private val file: File,
    private val fd: FileDescriptor,
    private val pfdToKeepAlive: ParcelFileDescriptor? = null,
    private val uriForReopen: Uri? = null,
    private val resolver: ContentResolver? = null
) : NativeFileHandle {

    override val byteSize: Long
        get() = try {
            Os.fstat(fd).st_size
        } catch (_: Throwable) {
            if (file.exists()) file.length() else 0L
        }

    override fun writeChunk(buffer: AlignedDirectBuffer, count: Int) {
        val view = buffer.view(count)
        while (view.hasRemaining()) {
            try {
                val n = Os.write(fd, view)
                if (n <= 0) throw StorageIOException.IoFailed("write", "返回值 $n")
            } catch (e: ErrnoException) {
                if (e.errno == OsConstants.EINTR) continue
                throw StorageIOException.IoFailed("write", Os.strerror(e.errno), e)
            }
        }
    }

    override fun readChunk(buffer: AlignedDirectBuffer, count: Int): Int {
        val view = buffer.view(count)
        var total = 0
        while (view.hasRemaining()) {
            try {
                val n = Os.read(fd, view)
                if (n <= 0) break
                total += n
            } catch (e: ErrnoException) {
                if (e.errno == OsConstants.EINTR) continue
                throw StorageIOException.IoFailed("read", Os.strerror(e.errno), e)
            }
        }
        return total
    }

    override fun pwriteChunk(buffer: AlignedDirectBuffer, count: Int, offset: Long) {
        val view = buffer.view(count)
        var pos = offset
        while (view.hasRemaining()) {
            try {
                val n = Os.pwrite(fd, view, pos)
                if (n <= 0) throw StorageIOException.IoFailed("pwrite", "返回值 $n")
                pos += n
            } catch (e: ErrnoException) {
                if (e.errno == OsConstants.EINTR) continue
                throw StorageIOException.IoFailed("pwrite", Os.strerror(e.errno), e)
            }
        }
    }

    override fun preadChunk(buffer: AlignedDirectBuffer, count: Int, offset: Long): Int {
        val view = buffer.view(count)
        var total = 0
        var pos = offset
        while (view.hasRemaining()) {
            try {
                val n = Os.pread(fd, view, pos)
                if (n <= 0) break
                total += n
                pos += n
            } catch (e: ErrnoException) {
                if (e.errno == OsConstants.EINTR) continue
                throw StorageIOException.IoFailed("pread", Os.strerror(e.errno), e)
            }
        }
        return total
    }

    override fun sync(policy: SyncPolicy) {
        when (policy) {
            SyncPolicy.NONE -> Unit
            SyncPolicy.FDATASYNC_END -> try {
                Os.fdatasync(fd)
            } catch (e: ErrnoException) {
                try {
                    Os.fsync(fd)
                } catch (e2: ErrnoException) {
                    throw StorageIOException.IoFailed("fdatasync", Os.strerror(e2.errno), e2)
                }
            }
            SyncPolicy.FSYNC_END, SyncPolicy.ODSYNC_PER_CHUNK -> try {
                Os.fsync(fd)
            } catch (e: ErrnoException) {
                throw StorageIOException.IoFailed("fsync", Os.strerror(e.errno), e)
            }
        }
    }

    override fun duplicateForWorker(mode: FileOpenMode, syncPolicy: SyncPolicy): NativeFileHandle {
        if (uriForReopen != null && resolver != null) {
            val modeStr = when (mode) {
                FileOpenMode.READ_ONLY -> "r"
                FileOpenMode.READ_WRITE -> "rw"
                FileOpenMode.WRITE_CREATE_TRUNCATE -> "wt"
            }
            val pfd = resolver.openFileDescriptor(uriForReopen, modeStr)
                ?: throw StorageIOException.OpenFailed(uriForReopen.toString(), "无法获取并发文件描述符")
            return AndroidOsFileHandle(file, pfd.fileDescriptor, pfd, uriForReopen, resolver)
        }
        return openPath(file, mode, syncPolicy)
    }

    override fun close() {
        if (pfdToKeepAlive != null) {
            try {
                pfdToKeepAlive.close()
            } catch (_: Throwable) {
            }
        } else {
            try {
                Os.close(fd)
            } catch (_: Throwable) {
            }
        }
    }

    companion object {
        fun openPath(file: File, mode: FileOpenMode, syncPolicy: SyncPolicy): AndroidOsFileHandle {
            var flags = when (mode) {
                FileOpenMode.WRITE_CREATE_TRUNCATE -> OsConstants.O_CREAT or OsConstants.O_WRONLY or OsConstants.O_TRUNC
                FileOpenMode.READ_ONLY -> OsConstants.O_RDONLY
                FileOpenMode.READ_WRITE -> OsConstants.O_RDWR
            }
            if (syncPolicy == SyncPolicy.ODSYNC_PER_CHUNK && mode != FileOpenMode.READ_ONLY) {
                flags = flags or OsConstants.O_DSYNC
            }
            return try {
                val fd = Os.open(file.absolutePath, flags, 0b110_000_000)
                AndroidOsFileHandle(file, fd)
            } catch (e: ErrnoException) {
                throw StorageIOException.OpenFailed(file.name, Os.strerror(e.errno), e)
            }
        }

        fun fromSafUri(resolver: ContentResolver, uri: Uri, mode: FileOpenMode): AndroidOsFileHandle {
            val modeStr = when (mode) {
                FileOpenMode.READ_ONLY -> "r"
                FileOpenMode.READ_WRITE -> "rw"
                FileOpenMode.WRITE_CREATE_TRUNCATE -> "w"
            }
            val pfd = try {
                resolver.openFileDescriptor(uri, modeStr)
            } catch (e: Throwable) {
                throw StorageIOException.OpenFailed(uri.toString(), e.message ?: "SAF 打开失败", e)
            } ?: throw StorageIOException.OpenFailed(uri.toString(), "ContentResolver 返回空句柄")
            return AndroidOsFileHandle(File(uri.lastPathSegment ?: "saf"), pfd.fileDescriptor, pfd, uri, resolver)
        }
    }
}

private class JvmChannelFileHandle(
    private val file: File,
    private val channel: FileChannel
) : NativeFileHandle {

    override val byteSize: Long get() = channel.size()

    override fun writeChunk(buffer: AlignedDirectBuffer, count: Int) {
        val view = buffer.view(count)
        while (view.hasRemaining()) {
            channel.write(view)
        }
    }

    override fun readChunk(buffer: AlignedDirectBuffer, count: Int): Int {
        val view = buffer.view(count)
        var total = 0
        while (view.hasRemaining()) {
            val n = channel.read(view)
            if (n <= 0) break
            total += n
        }
        return total
    }

    override fun pwriteChunk(buffer: AlignedDirectBuffer, count: Int, offset: Long) {
        val view = buffer.view(count)
        var pos = offset
        while (view.hasRemaining()) {
            val n = channel.write(view, pos)
            pos += n
        }
    }

    override fun preadChunk(buffer: AlignedDirectBuffer, count: Int, offset: Long): Int {
        val view = buffer.view(count)
        var total = 0
        var pos = offset
        while (view.hasRemaining()) {
            val n = channel.read(view, pos)
            if (n <= 0) break
            total += n
            pos += n
        }
        return total
    }

    override fun sync(policy: SyncPolicy) {
        when (policy) {
            SyncPolicy.NONE -> Unit
            SyncPolicy.FDATASYNC_END -> channel.force(false)
            SyncPolicy.FSYNC_END, SyncPolicy.ODSYNC_PER_CHUNK -> channel.force(true)
        }
    }

    override fun duplicateForWorker(mode: FileOpenMode, syncPolicy: SyncPolicy): NativeFileHandle {
        return openPath(file, mode, syncPolicy)
    }

    override fun close() {
        channel.close()
    }

    companion object {
        fun openPath(file: File, mode: FileOpenMode, syncPolicy: SyncPolicy): JvmChannelFileHandle {
            val opts = mutableListOf<StandardOpenOption>()
            when (mode) {
                FileOpenMode.WRITE_CREATE_TRUNCATE -> {
                    opts += StandardOpenOption.CREATE
                    opts += StandardOpenOption.WRITE
                    opts += StandardOpenOption.TRUNCATE_EXISTING
                }
                FileOpenMode.READ_ONLY -> opts += StandardOpenOption.READ
                FileOpenMode.READ_WRITE -> {
                    opts += StandardOpenOption.READ
                    opts += StandardOpenOption.WRITE
                }
            }
            if (syncPolicy == SyncPolicy.ODSYNC_PER_CHUNK && mode != FileOpenMode.READ_ONLY) {
                opts += StandardOpenOption.DSYNC
            }
            val ch = try {
                FileChannel.open(file.toPath(), *opts.toTypedArray())
            } catch (e: Throwable) {
                throw StorageIOException.OpenFailed(file.name, e.message ?: "无法打开", e)
            }
            return JvmChannelFileHandle(file, ch)
        }
    }
}

class SafStorageBackend(
    private val context: Context,
    private val treeUri: Uri,
    override val displayName: String,
    private val knownTotalBytes: Long = 0L,
    private val knownAvailableBytes: Long = 0L
) : StorageBackend {

    override val isInternal: Boolean = false
    private val resolver: ContentResolver = context.contentResolver
    private var cachedTempDir: DocumentFile? = null
    private val fileCache = mutableMapOf<String, DocumentFile>()

    override fun capacityInfo(): Pair<Long, Long> {
        // Attempt ParcelFileDescriptor + fstatvfs on tree root or temp file
        try {
            val rootDoc = DocumentFile.fromTreeUri(context, treeUri)
            val probeUri = rootDoc?.uri
            if (probeUri != null) {
                val docId = DocumentsContract.getTreeDocumentId(treeUri)
                val dirUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                resolver.openFileDescriptor(dirUri, "r")?.use { pfd ->
                    val vfs = Os.fstatvfs(pfd.fileDescriptor)
                    val total = vfs.f_blocks * vfs.f_frsize
                    val avail = vfs.f_bavail * vfs.f_frsize
                    if (total > 0) return total to avail
                }
            }
        } catch (_: Throwable) {
        }
        return knownTotalBytes to knownAvailableBytes
    }

    override fun fileSystemType(): String {
        val docId = try {
            DocumentsContract.getTreeDocumentId(treeUri)
        } catch (_: Throwable) {
            ""
        }
        val volumeHint = docId.substringBefore(':').lowercase()
        try {
            val mounts = File("/proc/mounts")
            if (mounts.exists() && mounts.canRead()) {
                var detected: String? = null
                mounts.forEachLine { line ->
                    val parts = line.split(' ')
                    if (parts.size >= 3) {
                        val mp = parts[1]
                        val fs = parts[2]
                        if (volumeHint.isNotBlank() && mp.lowercase().contains(volumeHint)) {
                            detected = LocalStorageBackend.normalizeFsName(fs)
                        }
                    }
                }
                if (detected != null) return detected!!
            }
        } catch (_: Throwable) {
        }
        return "exFAT / USB OTG"
    }

    override fun probeWritable(): Boolean {
        return try {
            val root = DocumentFile.fromTreeUri(context, treeUri) ?: return false
            val testName = ".fg_probe_${System.nanoTime()}.tmp"
            val created = root.createFile("application/octet-stream", testName) ?: return false
            created.delete()
            true
        } catch (_: Throwable) {
            false
        }
    }

    override fun prepareTempDir() {
        if (cachedTempDir != null && cachedTempDir!!.exists()) return
        val root = DocumentFile.fromTreeUri(context, treeUri)
            ?: throw StorageIOException.InvalidConfiguration("外接存储目录授权已失效，请重新挂载")
        val existing = root.findFile(StorageIOUtil.TEMP_DIR_NAME)
        cachedTempDir = if (existing != null && existing.isDirectory) {
            existing
        } else {
            root.createDirectory(StorageIOUtil.TEMP_DIR_NAME)
                ?: throw StorageIOException.IoFailed("mkdir", "无法在外接存储中创建临时目录")
        }
    }

    override fun cleanupTempDir() {
        try {
            fileCache.clear()
            val root = DocumentFile.fromTreeUri(context, treeUri) ?: return
            root.findFile(StorageIOUtil.TEMP_DIR_NAME)?.delete()
            cachedTempDir = null
        } catch (_: Throwable) {
        }
    }

    override fun openFile(name: String, mode: FileOpenMode, syncPolicy: SyncPolicy): NativeFileHandle {
        prepareTempDir()
        val temp = cachedTempDir ?: throw StorageIOException.IoFailed("open", "临时目录不可用")
        val sanitized = name.replace("/", "_")
        val docFile: DocumentFile = when (mode) {
            FileOpenMode.WRITE_CREATE_TRUNCATE -> {
                fileCache[sanitized]?.delete()
                temp.findFile(sanitized)?.delete()
                val created = temp.createFile("application/octet-stream", sanitized)
                    ?: throw StorageIOException.OpenFailed(sanitized, "SAF 创建文件失败")
                fileCache[sanitized] = created
                created
            }
            FileOpenMode.READ_ONLY, FileOpenMode.READ_WRITE -> {
                fileCache[sanitized] ?: temp.findFile(sanitized)?.also { fileCache[sanitized] = it }
                    ?: throw StorageIOException.OpenFailed(sanitized, "文件不存在")
            }
        }
        return AndroidOsFileHandle.fromSafUri(resolver, docFile.uri, mode)
    }

    override fun deleteFile(name: String) {
        val sanitized = name.replace("/", "_")
        fileCache.remove(sanitized)?.delete()
        cachedTempDir?.findFile(sanitized)?.delete()
    }

    override fun findLargestReadableFile(minBytes: Long): NativeFileHandle? {
        val root = DocumentFile.fromTreeUri(context, treeUri) ?: return null
        var best: DocumentFile? = null
        var bestLen = minBytes - 1
        var checked = 0
        for (doc in root.listFiles()) {
            checked++
            if (checked > 150) break
            if (doc.isFile && doc.canRead() && doc.length() > bestLen) {
                bestLen = doc.length()
                best = doc
            }
        }
        val chosen = best ?: return null
        return AndroidOsFileHandle.fromSafUri(resolver, chosen.uri, FileOpenMode.READ_ONLY)
    }
}
