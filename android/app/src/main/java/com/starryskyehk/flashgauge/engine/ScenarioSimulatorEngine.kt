package com.starryskyehk.flashgauge.engine

import com.starryskyehk.flashgauge.model.ScenarioItemResult
import com.starryskyehk.flashgauge.model.ScenarioKind
import com.starryskyehk.flashgauge.model.ScenarioSuiteResult
import com.starryskyehk.flashgauge.model.SyncPolicy
import com.starryskyehk.flashgauge.model.VolumeMetadata
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class ScenarioProgress(
    val currentKind: ScenarioKind,
    val completedCount: Int,
    val totalCount: Int,
    val statusMessage: String
)

object ScenarioSimulatorEngine {
    suspend fun runSuite(
        backend: StorageBackend,
        metadata: VolumeMetadata,
        kinds: List<ScenarioKind> = ScenarioKind.entries,
        token: CancellationToken,
        onProgress: (ScenarioProgress) -> Unit
    ): ScenarioSuiteResult = withContext(Dispatchers.IO) {
        if (metadata.isReadOnly) {
            throw StorageIOException.ReadOnlyVolume()
        }

        val startNs = StorageIOUtil.monotonicNanos()
        val (_, avail) = backend.capacityInfo()
        val safetyReserve = if (metadata.isInternal) 1_000_000_000L else 128_000_000L
        val safeAvail = if (avail > 0) max(0L, avail - safetyReserve) else 2_000_000_000L
        if (safeAvail < 128L * 1_048_576L) {
            throw StorageIOException.InsufficientSpace(128L * 1_048_576L + safetyReserve, avail)
        }

        backend.prepareTempDir()
        try {
            val results = mutableListOf<ScenarioItemResult>()
            val total = max(kinds.size, 1)

            for ((idx, kind) in kinds.withIndex()) {
                StorageIOUtil.checkCancel(token)
                onProgress(ScenarioProgress(kind, idx, total, "正在运行：${kind.title}..."))
                results += when (kind) {
                    ScenarioKind.VIDEO_4K60_STREAM -> runVideoStream(backend, safeAvail, token)
                    ScenarioKind.RAW_PHOTO_BURST -> runRawBurst(backend, safeAvail, token)
                    ScenarioKind.GAME_ASSET_LOAD -> runGameLoad(backend, safeAvail, token)
                    ScenarioKind.PHOTO_SMALL_FILES -> runSmallFiles(backend, token)
                    ScenarioKind.LARGE_FILE_COPY -> runLargeCopy(backend, safeAvail, token)
                }
            }

            val overall = if (results.isEmpty()) 0 else results.map { it.score }.average().roundToInt()
            val overallVerdict = when {
                overall >= 85 -> "全场景表现卓越，足以应付高码率外录、大型游戏与高频多文件读写。"
                overall >= 68 -> "综合体验良好，日常应用与常规视频导出流畅，极高码率连续场景需留意散热或缓存边界。"
                overall >= 48 -> "表现中等，小文件随机或高码率视频流可能出现可感知的等待或卡顿。"
                else -> "综合瓶颈较明显，建议仅用于冷备份或文档交换，不适合重载读写。"
            }

            val totalDuration = (StorageIOUtil.monotonicNanos() - startNs) / 1e9
            onProgress(ScenarioProgress(kinds.lastOrNull() ?: ScenarioKind.VIDEO_4K60_STREAM, total, total, "场景测试集已完成"))

            ScenarioSuiteResult(
                items = results,
                overallScore = overall,
                overallVerdict = overallVerdict,
                totalDurationSeconds = totalDuration
            )
        } finally {
            backend.cleanupTempDir()
        }
    }

    private fun runVideoStream(backend: StorageBackend, safeAvail: Long, token: CancellationToken): ScenarioItemResult {
        val name = "fg_sc_video.tmp"
        val targetBytes = min(1024L * 1_048_576L, max(128L * 1_048_576L, safeAvail / 3L))
        val chunkSize = 4 * 1_048_576
        val buf = AlignedDirectBuffer(chunkSize)
        buf.fillHighEntropy(0xAA11BB22L)

        val bucketRates = mutableListOf<Double>()
        var totalWritten = 0L
        val t0 = StorageIOUtil.monotonicNanos()

        try {
            backend.openFile(name, FileOpenMode.WRITE_CREATE_TRUNCATE, SyncPolicy.FDATASYNC_END).use { handle ->
                var bucketStart = t0
                var bucketBytes = 0L
                var salt = 1L

                while (totalWritten < targetBytes) {
                    StorageIOUtil.checkCancel(token)
                    val elapsedTotal = (StorageIOUtil.monotonicNanos() - t0) / 1e9
                    if (elapsedTotal > 8.5 && bucketRates.size >= 4) break

                    val chunk = min(chunkSize.toLong(), targetBytes - totalWritten).toInt()
                    buf.stampPageSalts(salt)
                    handle.writeChunk(buf, chunk)
                    salt++
                    totalWritten += chunk
                    bucketBytes += chunk

                    val now = StorageIOUtil.monotonicNanos()
                    val dt = (now - bucketStart) / 1e9
                    if (dt >= 1.0) {
                        bucketRates += (bucketBytes / 1_048_576.0) / dt
                        bucketStart = now
                        bucketBytes = 0L
                    }
                }
                handle.sync(SyncPolicy.FDATASYNC_END)
                if (bucketBytes > 0) {
                    val remDt = max(0.2, (StorageIOUtil.monotonicNanos() - bucketStart) / 1e9)
                    if (remDt >= 0.35 || bucketRates.isEmpty()) {
                        bucketRates += (bucketBytes / 1_048_576.0) / remDt
                    }
                }
            }
        } finally {
            backend.deleteFile(name)
        }

        val totalTime = max(0.01, (StorageIOUtil.monotonicNanos() - t0) / 1e9)
        val avgMBps = (totalWritten / 1_048_576.0) / totalTime
        val minBucket = bucketRates.minOrNull() ?: avgMBps
        val dropRiskCount = bucketRates.count { it < 220.0 }
        val passed = minBucket >= 220.0
        val score = (min(minBucket / 440.0, 1.0) * 65.0 + min(avgMBps / 600.0, 1.0) * 35.0).roundToInt().coerceIn(10, 100)
        val verdict = if (passed) {
            String.format("最低每秒稳态 %.0f MB/s ≥ 220 MB/s，满足 4K60 高码率视频零掉帧直录。", minBucket)
        } else {
            String.format("最低每秒速度曾跌至 %.0f MB/s（低于 220 MB/s 阈值，触发 %d 次低谷），4K60 存在掉帧风险。", minBucket, dropRiskCount)
        }

        return ScenarioItemResult(
            kind = ScenarioKind.VIDEO_4K60_STREAM,
            title = ScenarioKind.VIDEO_4K60_STREAM.title,
            primaryMetricLabel = "最低秒级稳态",
            primaryMetricValue = String.format("%.0f MB/s", minBucket),
            secondaryDetails = listOf(
                String.format("平均码流吞吐：%.0f MB/s", avgMBps),
                "低于 220 MB/s 风险秒数：$dropRiskCount 秒",
                String.format("累计写入测试量：%.0f MB", totalWritten / 1_048_576.0)
            ),
            score = score,
            passed = passed,
            verdict = verdict,
            durationSeconds = totalTime
        )
    }

    private fun runRawBurst(backend: StorageBackend, safeAvail: Long, token: CancellationToken): ScenarioItemResult {
        val fileSize = 32 * 1_048_576
        val maxFrames = min(24, max(4, (safeAvail / fileSize / 2L).toInt()))
        val buf = AlignedDirectBuffer(1_048_576)
        buf.fillHighEntropy(0x55112233L)
        val createdNames = mutableListOf<String>()

        val t0 = StorageIOUtil.monotonicNanos()
        try {
            var salt = 1L
            for (i in 0 until maxFrames) {
                StorageIOUtil.checkCancel(token)
                val name = "fg_sc_raw_$i.dng"
                createdNames += name
                backend.openFile(name, FileOpenMode.WRITE_CREATE_TRUNCATE, SyncPolicy.FDATASYNC_END).use { handle ->
                    repeat(fileSize / 1_048_576) {
                        buf.stampPageSalts(salt)
                        handle.writeChunk(buf, 1_048_576)
                        salt++
                    }
                    handle.sync(SyncPolicy.FDATASYNC_END)
                }
            }
        } finally {
            createdNames.forEach { backend.deleteFile(it) }
        }

        val elapsed = max(0.01, (StorageIOUtil.monotonicNanos() - t0) / 1e9)
        val fps = maxFrames / elapsed
        val mbps = (maxFrames.toLong() * fileSize / 1_048_576.0) / elapsed
        val passed = fps >= 4.0
        val score = (min(fps / 15.0, 1.0) * 100.0).roundToInt().coerceIn(15, 100)

        return ScenarioItemResult(
            kind = ScenarioKind.RAW_PHOTO_BURST,
            title = ScenarioKind.RAW_PHOTO_BURST.title,
            primaryMetricLabel = "有效连拍落盘",
            primaryMetricValue = String.format("%.1f fps", fps),
            secondaryDetails = listOf(
                String.format("吞吐速率：%.0f MB/s", mbps),
                String.format("完成 %d 张 32MB RAW 用时：%.2f s", maxFrames, elapsed)
            ),
            score = score,
            passed = passed,
            verdict = if (passed) "相机连拍缓冲清空极快，可流畅连拍 50MP RAW。" else "多文件连续落盘较慢，连拍后需要等待缓存清空。",
            durationSeconds = elapsed
        )
    }

    private fun runGameLoad(backend: StorageBackend, safeAvail: Long, token: CancellationToken): ScenarioItemResult {
        val bundleCount = if (safeAvail > 512L * 1_048_576L) 32 else 16
        val bundleBytes = 4 * 1_048_576
        val shaderCount = 100
        val shaderBytes = 16 * 1024
        val names = mutableListOf<String>()

        try {
            for (i in 0 until bundleCount) {
                val n = "fg_sc_pak_$i.bin"
                names += n
                StorageIOUtil.preallocateOrWriteFile(backend, n, bundleBytes.toLong(), 1_048_576, SyncPolicy.FDATASYNC_END, (i + 1).toLong(), token)
            }
            for (i in 0 until shaderCount) {
                val n = "fg_sc_shd_$i.bin"
                names += n
                StorageIOUtil.preallocateOrWriteFile(backend, n, shaderBytes.toLong(), shaderBytes, SyncPolicy.NONE, (i + 500).toLong(), token)
            }

            val readBuf = AlignedDirectBuffer(1_048_576)
            var totalRead = 0L
            val t0 = StorageIOUtil.monotonicNanos()
            for (n in names) {
                StorageIOUtil.checkCancel(token)
                backend.openFile(n, FileOpenMode.READ_ONLY, SyncPolicy.NONE).use { handle ->
                    while (true) {
                        val r = handle.readChunk(readBuf, 1_048_576)
                        if (r <= 0) break
                        totalRead += r
                    }
                }
            }
            val elapsed = max(0.01, (StorageIOUtil.monotonicNanos() - t0) / 1e9)
            val mbps = (totalRead / 1_048_576.0) / elapsed
            val est2GBSeconds = 2048.0 / max(mbps, 1.0)
            val passed = mbps >= 150.0
            val score = (min(mbps / 1000.0, 1.0) * 100.0).roundToInt().coerceIn(15, 100)

            return ScenarioItemResult(
                kind = ScenarioKind.GAME_ASSET_LOAD,
                title = ScenarioKind.GAME_ASSET_LOAD.title,
                primaryMetricLabel = "2GB 关卡冷加载预估",
                primaryMetricValue = String.format("%.1f 秒", est2GBSeconds),
                secondaryDetails = listOf(
                    String.format("综合资源冷读速率：%.0f MB/s", mbps),
                    "混合读取 $bundleCount 个资产包 + $shaderCount 个着色器"
                ),
                score = score,
                passed = passed,
                verdict = if (passed) "大型 3D 场景与纹理流式加载响应迅速。" else "资源冷加载偏慢，进入大型游戏开放世界地图等待较久。",
                durationSeconds = elapsed
            )
        } finally {
            names.forEach { backend.deleteFile(it) }
        }
    }

    private fun runSmallFiles(backend: StorageBackend, token: CancellationToken): ScenarioItemResult {
        val totalFiles = 300
        val fileSize = 64 * 1024
        val buf = AlignedDirectBuffer(fileSize)
        buf.fillHighEntropy(0x778899AAL)
        val names = ArrayList<String>(totalFiles)

        val t0 = StorageIOUtil.monotonicNanos()
        try {
            for (idx in 0 until totalFiles) {
                StorageIOUtil.checkCancel(token)
                val name = "fg_sc_sm_${idx / 50}_${idx % 50}.dat"
                names += name
                backend.openFile(name, FileOpenMode.WRITE_CREATE_TRUNCATE, SyncPolicy.NONE).use { handle ->
                    buf.stampPageSalts(idx.toLong())
                    handle.writeChunk(buf, fileSize)
                }
            }
            for (name in names) {
                StorageIOUtil.checkCancel(token)
                backend.openFile(name, FileOpenMode.READ_ONLY, SyncPolicy.NONE).use { handle ->
                    handle.readChunk(buf, fileSize)
                }
            }
            for (name in names) {
                backend.deleteFile(name)
            }
        } finally {
            names.forEach { backend.deleteFile(it) }
        }

        val elapsed = max(0.01, (StorageIOUtil.monotonicNanos() - t0) / 1e9)
        val filesPerSec = totalFiles / elapsed
        val avgCycleMs = (elapsed * 1000.0) / totalFiles
        val passed = filesPerSec >= 120.0
        val score = (min(filesPerSec / 650.0, 1.0) * 100.0).roundToInt().coerceIn(15, 100)

        return ScenarioItemResult(
            kind = ScenarioKind.PHOTO_SMALL_FILES,
            title = ScenarioKind.PHOTO_SMALL_FILES.title,
            primaryMetricLabel = "小文件全周期吞吐",
            primaryMetricValue = String.format("%.0f 个/秒", filesPerSec),
            secondaryDetails = listOf(
                String.format("单文件创建+读取+删除均值：%.2f ms", avgCycleMs),
                String.format("完成 %d 个 64KB 缩略图/消息文件用时 %.2f s", totalFiles, elapsed)
            ),
            score = score,
            passed = passed,
            verdict = if (passed) "目录元数据与海量碎片文件检索/清理流畅。" else "小文件创建与元数据调度耗时较高，微信/相册大批量同步偏慢。",
            durationSeconds = elapsed
        )
    }

    private fun runLargeCopy(backend: StorageBackend, safeAvail: Long, token: CancellationToken): ScenarioItemResult {
        val srcName = "fg_sc_copy_src.tmp"
        val dstName = "fg_sc_copy_dst.tmp"
        val copyBytes = min(256L * 1_048_576L, max(64L * 1_048_576L, safeAvail / 4L))

        try {
            StorageIOUtil.preallocateOrWriteFile(backend, srcName, copyBytes, 2 * 1_048_576, SyncPolicy.FDATASYNC_END, 0xCCDDEEFFL, token)
            val bufSize = 4 * 1_048_576
            val buf = AlignedDirectBuffer(bufSize)
            val t0 = StorageIOUtil.monotonicNanos()
            var copied = 0L

            backend.openFile(srcName, FileOpenMode.READ_ONLY, SyncPolicy.NONE).use { src ->
                backend.openFile(dstName, FileOpenMode.WRITE_CREATE_TRUNCATE, SyncPolicy.FDATASYNC_END).use { dst ->
                    while (true) {
                        StorageIOUtil.checkCancel(token)
                        val n = src.readChunk(buf, bufSize)
                        if (n <= 0) break
                        dst.writeChunk(buf, n)
                        copied += n
                    }
                    dst.sync(SyncPolicy.FDATASYNC_END)
                }
            }

            val elapsed = max(0.01, (StorageIOUtil.monotonicNanos() - t0) / 1e9)
            val copyMBps = (copied / 1_048_576.0) / elapsed
            val est10GBSec = (10.0 * 1024.0) / max(copyMBps, 1.0)
            val est50GBMin = (50.0 * 1024.0) / max(copyMBps, 1.0) / 60.0
            val passed = copyMBps >= 120.0
            val score = (min(copyMBps / 650.0, 1.0) * 100.0).roundToInt().coerceIn(15, 100)

            return ScenarioItemResult(
                kind = ScenarioKind.LARGE_FILE_COPY,
                title = ScenarioKind.LARGE_FILE_COPY.title,
                primaryMetricLabel = "实测同盘复制速度",
                primaryMetricValue = String.format("%.0f MB/s", copyMBps),
                secondaryDetails = listOf(
                    String.format("预计传输 10 GB 视频耗时：%.1f 秒", est10GBSec),
                    String.format("预计备份 50 GB 素材耗时：%.1f 分钟", est50GBMin)
                ),
                score = score,
                passed = passed,
                verdict = if (passed) "大文件剪辑导出与迁移效率很高。" else "大文件持续复制吞吐较低，50 GB 以上备份需预留较长时间。",
                durationSeconds = elapsed
            )
        } finally {
            backend.deleteFile(srcName)
            backend.deleteFile(dstName)
        }
    }
}
