package com.starryskyehk.flashgauge.service

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.storage.StorageManager
import androidx.documentfile.provider.DocumentFile
import com.starryskyehk.flashgauge.engine.LocalStorageBackend
import com.starryskyehk.flashgauge.engine.SafStorageBackend
import com.starryskyehk.flashgauge.engine.StorageBackend
import com.starryskyehk.flashgauge.engine.StorageIOException
import com.starryskyehk.flashgauge.model.StorageTarget
import com.starryskyehk.flashgauge.model.VolumeMetadata
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
private data class SavedSafEntry(
    val id: String,
    val displayName: String,
    val treeUriString: String,
    val volumeUuid: String? = null
)

class ExternalStorageManager(private val context: Context) {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }
    private val bookmarksFile = File(context.filesDir, "FlashGauge/external_saf_v1.json").apply {
        parentFile?.mkdirs()
    }

    var targets: List<StorageTarget> = emptyList()
        private set

    var selectedTargetId: String = "internal"
    var lastStatusMessage: String? = null

    init {
        reloadAllTargets()
    }

    val selectedTarget: StorageTarget
        get() = targets.firstOrNull { it.id == selectedTargetId } ?: targets.first()

    fun internalRootDir(): File = context.cacheDir

    fun reloadAllTargets() {
        val next = mutableListOf<StorageTarget>()
        next += buildInternalTarget()

        // Also list any directly accessible app-specific removable SD/USB directories via getExternalFilesDirs
        val extDirs = context.getExternalFilesDirs(null)
        val storageManager = context.getSystemService(Context.STORAGE_SERVICE) as? StorageManager
        if (extDirs != null && extDirs.size > 1) {
            for (i in 1 until extDirs.size) {
                val dir = extDirs[i] ?: continue
                if (!dir.exists()) continue
                val volDesc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    storageManager?.getStorageVolume(dir)?.getDescription(context)
                } else null
                val name = volDesc ?: "外置存储卡 #${i}"
                val backend = LocalStorageBackend(dir, isInternal = false, displayName = name)
                val cap = backend.capacityInfo()
                val fs = backend.fileSystemType()
                val used = (cap.first - cap.second).coerceAtLeast(0L)
                val occ = if (cap.first > 0) used.toDouble() / cap.first.toDouble() * 100.0 else 0.0
                val id = "ext_app:$i:${dir.absolutePath.hashCode()}"
                next += StorageTarget(
                    id = id,
                    displayName = name,
                    isExternal = true,
                    localPath = dir.absolutePath,
                    metadata = VolumeMetadata(
                        name = name,
                        fileSystemType = fs,
                        totalBytes = cap.first,
                        availableBytes = cap.second,
                        usedBytes = used,
                        occupancyPercent = occ,
                        isInternal = false,
                        isRemovable = true,
                        isReadOnly = !backend.probeWritable(),
                        volumeUUID = null
                    )
                )
            }
        }

        // Load SAF mounted external USB OTG / SD card roots
        val saved = loadSavedEntries()
        val retained = mutableListOf<SavedSafEntry>()
        for (entry in saved) {
            val uri = Uri.parse(entry.treeUriString)
            val doc = try {
                DocumentFile.fromTreeUri(context, uri)
            } catch (_: Throwable) {
                null
            }
            if (doc != null && doc.exists()) {
                val backend = SafStorageBackend(context, uri, entry.displayName)
                val cap = backend.capacityInfo()
                val fs = backend.fileSystemType()
                val used = (cap.first - cap.second).coerceAtLeast(0L)
                val occ = if (cap.first > 0) used.toDouble() / cap.first.toDouble() * 100.0 else 0.0
                val writable = backend.probeWritable()
                next += StorageTarget(
                    id = entry.id,
                    displayName = entry.displayName,
                    isExternal = true,
                    treeUriString = entry.treeUriString,
                    metadata = VolumeMetadata(
                        name = entry.displayName,
                        fileSystemType = fs,
                        totalBytes = cap.first,
                        availableBytes = cap.second,
                        usedBytes = used,
                        occupancyPercent = occ,
                        isInternal = false,
                        isRemovable = true,
                        isReadOnly = !writable,
                        volumeUUID = entry.volumeUuid
                    )
                )
                retained += entry
            }
        }
        if (retained.size != saved.size) {
            saveEntries(retained)
        }

        targets = next
        if (targets.none { it.id == selectedTargetId }) {
            selectedTargetId = "internal"
        }
    }

    fun refreshSelectedTargetMetadata() {
        reloadAllTargets()
    }

    fun addExternalTreeUri(treeUri: Uri): StorageTarget? {
        try {
            val takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            context.contentResolver.takePersistableUriPermission(treeUri, takeFlags)
        } catch (_: Throwable) {
            try {
                context.contentResolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Throwable) {
            }
        }

        val doc = DocumentFile.fromTreeUri(context, treeUri)
        val rawName = doc?.name?.takeIf { it.isNotBlank() } ?: "USB OTG 外接存储"
        val backend = SafStorageBackend(context, treeUri, rawName)
        val cap = backend.capacityInfo()
        val fs = backend.fileSystemType()
        val id = StorageTarget.makeExternalId(rawName, cap.first, treeUri.lastPathSegment)

        val updated = loadSavedEntries().filter { it.id != id } + SavedSafEntry(
            id = id,
            displayName = rawName,
            treeUriString = treeUri.toString(),
            volumeUuid = treeUri.lastPathSegment
        )
        saveEntries(updated)
        lastStatusMessage = "已挂载外接存储：$rawName ($fs)"
        reloadAllTargets()
        selectedTargetId = id
        return targets.firstOrNull { it.id == id }
    }

    fun removeExternalTarget(id: String) {
        if (id == "internal") return
        val entry = loadSavedEntries().firstOrNull { it.id == id }
        if (entry != null) {
            try {
                context.contentResolver.releasePersistableUriPermission(
                    Uri.parse(entry.treeUriString),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: Throwable) {
            }
        }
        saveEntries(loadSavedEntries().filter { it.id != id })
        if (selectedTargetId == id) selectedTargetId = "internal"
        reloadAllTargets()
    }

    fun openBackend(target: StorageTarget): Pair<StorageBackend, VolumeMetadata> {
        if (!target.isExternal) {
            val fresh = buildInternalTarget()
            return LocalStorageBackend(internalRootDir(), isInternal = true, displayName = fresh.displayName) to fresh.metadata
        }
        val localPath = target.localPath
        if (localPath != null) {
            val dir = File(localPath)
            if (!dir.exists()) {
                throw StorageIOException.InvalidConfiguration("外接存储目录已断开或不可访问")
            }
            val backend = LocalStorageBackend(dir, isInternal = false, displayName = target.displayName)
            val cap = backend.capacityInfo()
            val used = (cap.first - cap.second).coerceAtLeast(0L)
            val occ = if (cap.first > 0) used.toDouble() / cap.first.toDouble() * 100.0 else 0.0
            val meta = target.metadata.copy(
                totalBytes = cap.first,
                availableBytes = cap.second,
                usedBytes = used,
                occupancyPercent = occ,
                fileSystemType = backend.fileSystemType(),
                isReadOnly = !backend.probeWritable()
            )
            return backend to meta
        }

        val uriStr = target.treeUriString
            ?: throw StorageIOException.InvalidConfiguration("缺少外接存储授权 URI，请重新选择挂载")
        val uri = Uri.parse(uriStr)
        val doc = DocumentFile.fromTreeUri(context, uri)
        if (doc == null || !doc.exists()) {
            throw StorageIOException.InvalidConfiguration("外接存储已断开连接，请确认 USB OTG 后重试")
        }
        val backend = SafStorageBackend(context, uri, target.displayName)
        val cap = backend.capacityInfo()
        val used = (cap.first - cap.second).coerceAtLeast(0L)
        val occ = if (cap.first > 0) used.toDouble() / cap.first.toDouble() * 100.0 else 0.0
        val meta = target.metadata.copy(
            totalBytes = cap.first,
            availableBytes = cap.second,
            usedBytes = used,
            occupancyPercent = occ,
            fileSystemType = backend.fileSystemType(),
            isReadOnly = !backend.probeWritable()
        )
        return backend to meta
    }

    fun cleanupAllOrphanedTempFiles() {
        try {
            LocalStorageBackend(internalRootDir()).cleanupTempDir()
        } catch (_: Throwable) {
        }
        for (target in targets.filter { it.isExternal }) {
            try {
                openBackend(target).first.cleanupTempDir()
            } catch (_: Throwable) {
            }
        }
    }

    fun detectedSystemRemovableVolumesSummary(): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return null
        val sm = context.getSystemService(Context.STORAGE_SERVICE) as? StorageManager ?: return null
        val removable = sm.storageVolumes.filter { it.isRemovable }
        if (removable.isEmpty()) return null
        val names = removable.map { it.getDescription(context) ?: "可移动卷" }
        return "系统检测到可移动存储：${names.joinToString("、")}"
    }

    private fun buildInternalTarget(): StorageTarget {
        val backend = LocalStorageBackend(internalRootDir(), isInternal = true, displayName = "手机内置存储")
        val cap = backend.capacityInfo()
        val used = (cap.first - cap.second).coerceAtLeast(0L)
        val occ = if (cap.first > 0) used.toDouble() / cap.first.toDouble() * 100.0 else 0.0
        return StorageTarget(
            id = "internal",
            displayName = "手机内置存储",
            isExternal = false,
            localPath = internalRootDir().absolutePath,
            metadata = VolumeMetadata(
                name = "手机内置存储",
                fileSystemType = backend.fileSystemType(),
                totalBytes = cap.first,
                availableBytes = cap.second,
                usedBytes = used,
                occupancyPercent = occ,
                isInternal = true,
                isRemovable = false,
                isReadOnly = false
            )
        )
    }

    private fun loadSavedEntries(): List<SavedSafEntry> {
        if (!bookmarksFile.exists()) return emptyList()
        return try {
            json.decodeFromString<List<SavedSafEntry>>(bookmarksFile.readText())
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun saveEntries(entries: List<SavedSafEntry>) {
        try {
            bookmarksFile.writeText(json.encodeToString(entries))
        } catch (_: Throwable) {
        }
    }
}
