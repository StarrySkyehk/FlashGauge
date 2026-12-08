package com.starryskyehk.flashgauge.engine

import com.starryskyehk.flashgauge.model.OccupancyPoint
import com.starryskyehk.flashgauge.model.OccupancyTestResult
import com.starryskyehk.flashgauge.model.SyncPolicy
import com.starryskyehk.flashgauge.model.VolumeMetadata
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

data class OccupancyProgress(
    val stageName: String,
    val currentTargetPercent: Double,
    val actualOccupancyPercent: Double,
    val fractionCompleted: Double,
    val completedPoints: List<OccupancyPoint>
)

object OccupancyImpactEngine {
    suspend fun run(
        backend: StorageBackend,
        metadata: VolumeMetadata,
        targetCheckpoints: List<Double>,
        thermalProvider: () -> Int,
        token: CancellationToken,
        onProgress: (OccupancyProgress) -> Unit
    ): OccupancyTestResult = withContext(Dispatchers.IO) {
        if (metadata.isReadOnly) {
            throw StorageIOException.ReadOnlyVolume()
        }

        val initialCap = backend.capacityInfo()
        val totalBytes = initialCap.first
        val availBytes = initialCap.second
        if (totalBytes <= 0) {
            throw StorageIOException.InvalidConfiguration("无法获取当前存储卷的总容量与可用空间。")
        }

        val safetyReserveBytes = if (metadata.isInternal) 2_000_000_000L else 512_000_000L
        val miniBenchBytes = min(
            128L * 1_048_576L,
            max(32L * 1_048_576L, (availBytes - safetyReserveBytes) / 4L)
        )
        if (availBytes <= safetyReserveBytes + miniBenchBytes) {
            throw StorageIOException.InsufficientSpace(safetyReserveBytes + miniBenchBytes, availBytes)
        }

        val baselineOcc = (totalBytes - availBytes).toDouble() / totalBytes.toDouble() * 100.0
        val validTargets = targetCheckpoints
            .map { it.coerceIn(baselineOcc + 2.0, 96.0) }
            .filter { targetPct ->
                val targetFree = (totalBytes.toDouble() * (1.0 - targetPct / 100.0)).toLong()
                val effectiveFree = max(targetFree, safetyReserveBytes)
                val actualPct = (totalBytes - effectiveFree).toDouble() / totalBytes.toDouble() * 100.0
                actualPct > baselineOcc + 1.5
            }
            .sorted()

        backend.prepareTempDir()
        try {
            val totalStages = 1 + validTargets.size
            val points = mutableListOf<OccupancyPoint>()

            onProgress(
                OccupancyProgress(
                    stageName = String.format("基准状态测试（当前占用 %.1f%%）", baselineOcc),
                    currentTargetPercent = baselineOcc,
                    actualOccupancyPercent = baselineOcc,
                    fractionCompleted = 0.05,
                    completedPoints = emptyList()
                )
            )
            val baseMetrics = runMiniBench(backend, miniBenchBytes, "base", thermalProvider, token)
            val basePoint = OccupancyPoint(
                targetOccupancyPercent = baselineOcc,
                actualOccupancyPercent = baselineOcc,
                seqWriteMBps = baseMetrics.seqW,
                seqReadMBps = baseMetrics.seqR,
                rand4KWriteIOPS = baseMetrics.r4kW,
                rand4KReadIOPS = baseMetrics.r4kR,
                isBaseline = true
            )
            points += basePoint

            var ballastSegIdx = 0
            var ballastCounter = 100L
            val ballastSegmentMax = 1024L * 1_048_576L
            val ballastChunk = 4 * 1_048_576
            val ballastBuffer = AlignedDirectBuffer(ballastChunk)
            ballastBuffer.fillHighEntropy(0xDEADBEEFCAFE0001uL.toLong())

            for ((idx, targetPct) in validTargets.withIndex()) {
                StorageIOUtil.checkCancel(token)

                val capNow = backend.capacityInfo()
                val targetFree = max(
                    safetyReserveBytes + miniBenchBytes,
                    (capNow.first.toDouble() * (1.0 - targetPct / 100.0)).toLong()
                )
                var bytesToFill = max(0L, capNow.second - targetFree)

                while (bytesToFill > 16L * 1_048_576L) {
                    StorageIOUtil.checkCancel(token)
                    val segBytes = min(bytesToFill, ballastSegmentMax)
                    val segName = "fg_ballast_$ballastSegIdx.tmp"
                    ballastSegIdx++

                    backend.openFile(segName, FileOpenMode.WRITE_CREATE_TRUNCATE, SyncPolicy.FDATASYNC_END).use { handle ->
                        var written = 0L
                        while (written < segBytes) {
                            StorageIOUtil.checkCancel(token)
                            val chunk = min(ballastChunk.toLong(), segBytes - written).toInt()
                            ballastBuffer.stampPageSalts(ballastCounter)
                            handle.writeChunk(ballastBuffer, chunk)
                            ballastCounter++
                            written += chunk

                            if (written % (64L * 1_048_576L) == 0L) {
                                val curCap = backend.capacityInfo()
                                val curOcc = (curCap.first - curCap.second).toDouble() / max(curCap.first, 1L).toDouble() * 100.0
                                onProgress(
                                    OccupancyProgress(
                                        stageName = String.format("写入高熵填充数据至 %.0f%%（当前 %.1f%%）...", targetPct, curOcc),
                                        currentTargetPercent = targetPct,
                                        actualOccupancyPercent = curOcc,
                                        fractionCompleted = (idx + 0.5) / totalStages.toDouble(),
                                        completedPoints = points.toList()
                                    )
                                )
                            }
                        }
                        handle.sync(SyncPolicy.FDATASYNC_END)
                    }
                    bytesToFill -= segBytes
                }

                val capAfter = backend.capacityInfo()
                val actualOcc = (capAfter.first - capAfter.second).toDouble() / max(capAfter.first, 1L).toDouble() * 100.0

                onProgress(
                    OccupancyProgress(
                        stageName = String.format("在 %.1f%% 占用率下执行性能采样...", actualOcc),
                        currentTargetPercent = targetPct,
                        actualOccupancyPercent = actualOcc,
                        fractionCompleted = (idx + 0.85) / totalStages.toDouble(),
                        completedPoints = points.toList()
                    )
                )

                val metrics = runMiniBench(backend, miniBenchBytes, "occ$idx", thermalProvider, token)
                points += OccupancyPoint(
                    targetOccupancyPercent = targetPct,
                    actualOccupancyPercent = actualOcc,
                    seqWriteMBps = metrics.seqW,
                    seqReadMBps = metrics.seqR,
                    rand4KWriteIOPS = metrics.r4kW,
                    rand4KReadIOPS = metrics.r4kR,
                    isBaseline = false
                )
            }

            val lastPoint = points.last()
            val seqDrop = if (basePoint.seqWriteMBps > 0) {
                max(0.0, (basePoint.seqWriteMBps - lastPoint.seqWriteMBps) / basePoint.seqWriteMBps * 100.0)
            } else 0.0
            val randDrop = if (basePoint.rand4KWriteIOPS > 0) {
                max(0.0, (basePoint.rand4KWriteIOPS - lastPoint.rand4KWriteIOPS) / basePoint.rand4KWriteIOPS * 100.0)
            } else 0.0

            val knee = points.firstOrNull { pt ->
                if (pt.isBaseline) return@firstOrNull false
                val seqRatio = if (basePoint.seqWriteMBps > 0) (basePoint.seqWriteMBps - pt.seqWriteMBps) / basePoint.seqWriteMBps else 0.0
                val randRatio = if (basePoint.rand4KWriteIOPS > 0) (basePoint.rand4KWriteIOPS - pt.rand4KWriteIOPS) / basePoint.rand4KWriteIOPS else 0.0
                seqRatio >= 0.15 || randRatio >= 0.15
            }?.actualOccupancyPercent

            val summary: String
            val recommendation: String
            if (points.size <= 1) {
                summary = String.format("当前已用空间高达 %.1f%%，安全余量不足以进一步填充，仅完成基线采样。", baselineOcc)
                recommendation = "建议先清理部分文件以恢复至少 15%–20% 的可用空间。"
            } else if (knee != null) {
                summary = String.format(
                    "满盘衰减测试完成：占用率达到 %.1f%% 时出现明显性能拐点（≥15%% 衰减），满载时顺序写入下降 %.1f%%、随机 4K 写入下降 %.1f%%。",
                    knee,
                    seqDrop,
                    randDrop
                )
                recommendation = String.format(
                    "建议将此存储设备的日常空间占用率控制在 %.0f%% 以内，保留足够空闲块用于动态 SLC 与垃圾回收。",
                    max(60.0, knee - 5.0)
                )
            } else {
                summary = String.format(
                    "从 %.1f%% 填充至 %.1f%% 期间表现稳健：顺序写入变化 %.1f%%，随机 4K 写入变化 %.1f%%，未出现显著断崖。",
                    basePoint.actualOccupancyPercent,
                    lastPoint.actualOccupancyPercent,
                    seqDrop,
                    randDrop
                )
                recommendation = "主控在较高占用率下仍保有良好的空闲块调度，但仍建议长期预留 ≥ 15% 可用空间。"
            }

            OccupancyTestResult(
                points = points,
                degradationKneePercent = knee,
                seqWriteDropPercent = seqDrop,
                rand4KWriteDropPercent = randDrop,
                summary = summary,
                recommendation = recommendation
            )
        } finally {
            backend.cleanupTempDir()
        }
    }

    private data class MiniBenchOutput(
        val seqW: Double,
        val seqR: Double,
        val r4kW: Double,
        val r4kR: Double
    )

    private fun runMiniBench(
        backend: StorageBackend,
        benchBytes: Long,
        tag: String,
        thermalProvider: () -> Int,
        token: CancellationToken
    ): MiniBenchOutput {
        val seqPrefix = "fg_occ_seq_$tag"
        val randName = "fg_occ_rand_$tag.tmp"
        var segs = emptyList<String>()
        try {
            val seqWOut = BenchmarkEngine.runSequentialWrite(
                backend = backend,
                namePrefix = seqPrefix,
                totalBytes = benchBytes,
                blockSizeBytes = 1_048_576,
                syncPolicy = SyncPolicy.FDATASYNC_END,
                isFAT32 = false,
                thermalProvider = thermalProvider,
                token = token,
                startNs = StorageIOUtil.monotonicNanos(),
                onSample = {}
            )
            segs = seqWOut.segmentNames
            val seqR = BenchmarkEngine.runSequentialRead(
                backend = backend,
                segmentNames = segs,
                blockSizeBytes = 1_048_576,
                thermalProvider = thermalProvider,
                token = token,
                startNs = StorageIOUtil.monotonicNanos(),
                onSample = {}
            )
            segs.forEach { backend.deleteFile(it) }
            segs = emptyList()

            val randBytes = min(benchBytes, 64L * 1_048_576L)
            StorageIOUtil.preallocateOrWriteFile(
                backend = backend,
                name = randName,
                byteCount = randBytes,
                chunkSize = 1_048_576,
                syncPolicy = SyncPolicy.FDATASYNC_END,
                token = token
            )
            val r4kW = BenchmarkEngine.runRandom4K(
                backend = backend,
                name = randName,
                fileBytes = randBytes,
                blockSize = 4096,
                isWrite = true,
                queueDepth = 4,
                durationSeconds = 2.0,
                syncPolicy = SyncPolicy.FDATASYNC_END,
                token = token,
                onTick = { _, _ -> }
            )
            val r4kR = BenchmarkEngine.runRandom4K(
                backend = backend,
                name = randName,
                fileBytes = randBytes,
                blockSize = 4096,
                isWrite = false,
                queueDepth = 4,
                durationSeconds = 2.0,
                syncPolicy = SyncPolicy.NONE,
                token = token,
                onTick = { _, _ -> }
            )
            return MiniBenchOutput(seqWOut.mbps, seqR, r4kW.iops, r4kR.iops)
        } finally {
            segs.forEach { backend.deleteFile(it) }
            backend.deleteFile(randName)
        }
    }
}
