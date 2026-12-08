package com.starryskyehk.flashgauge.engine

import com.starryskyehk.flashgauge.model.SpeedSample
import com.starryskyehk.flashgauge.model.StressConfig
import com.starryskyehk.flashgauge.model.StressTestResult
import com.starryskyehk.flashgauge.model.SyncPolicy
import com.starryskyehk.flashgauge.model.VolumeMetadata
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

data class StressProgress(
    val writtenGB: Double,
    val targetGB: Double,
    val instantMBps: Double,
    val rollingAvgMBps: Double,
    val peakMBps: Double,
    val samples: List<SpeedSample>,
    val thermalLevel: Int,
    val statusMessage: String
)

object StressTestEngine {
    suspend fun run(
        backend: StorageBackend,
        metadata: VolumeMetadata,
        rawConfig: StressConfig,
        baselineSeqReadMBps: Double? = null,
        baseline4KReadIOPS: Double? = null,
        baseline4KWriteIOPS: Double? = null,
        thermalProvider: () -> Int,
        token: CancellationToken,
        onProgress: (StressProgress) -> Unit
    ): StressTestResult = withContext(Dispatchers.IO) {
        if (metadata.isReadOnly) {
            throw StorageIOException.ReadOnlyVolume()
        }

        val config = rawConfig.clamped()
        val (_, avail) = backend.capacityInfo()
        val safetyReserve = if (metadata.isInternal) 1_500_000_000L else 256_000_000L
        val safeAvail = max(0L, avail - safetyReserve)

        val requestedBytes = (config.targetSizeGB * 1_000_000_000.0).toLong()
        val segmentCapBytes = min(config.segmentSizeMB, if (metadata.isFAT32Limited) 1536 else 2048).toLong() * 1_048_576L
        val chunkBytes = max(1_048_576, config.blockSizeMB * 1_048_576)

        val effectiveTargetBytes: Long = if (config.rollingWindowMode) {
            val windowBytes = (config.rollingWindowGB * 1_000_000_000.0).toLong()
            if (safeAvail > 0 && windowBytes > safeAvail) {
                throw StorageIOException.InsufficientSpace(windowBytes + safetyReserve, avail)
            }
            requestedBytes
        } else {
            if (safeAvail > 0 && requestedBytes > safeAvail) {
                if (safeAvail < 2_000_000_000L) {
                    throw StorageIOException.InsufficientSpace(2_000_000_000L + safetyReserve, avail)
                }
                safeAvail
            } else {
                requestedBytes
            }
        }

        backend.prepareTempDir()
        try {
            var measuredSeqRead = baselineSeqReadMBps
            var measured4KRead = baseline4KReadIOPS
            var measured4KWrite = baseline4KWriteIOPS

            if (measured4KRead == null || measured4KWrite == null) {
                onProgress(
                    StressProgress(
                        writtenGB = 0.0,
                        targetGB = effectiveTargetBytes / 1_000_000_000.0,
                        instantMBps = 0.0,
                        rollingAvgMBps = 0.0,
                        peakMBps = 0.0,
                        samples = emptyList(),
                        thermalLevel = thermalProvider(),
                        statusMessage = "预检随机 4K 特征用于颗粒推断..."
                    )
                )
                val probeName = "fg_nand_probe.tmp"
                val probeBytes = min(128L * 1_048_576L, max(32L * 1_048_576L, if (safeAvail > 0) safeAvail / 8 else 64L * 1_048_576L))
                try {
                    StorageIOUtil.preallocateOrWriteFile(
                        backend = backend,
                        name = probeName,
                        byteCount = probeBytes,
                        chunkSize = 1_048_576,
                        syncPolicy = SyncPolicy.FDATASYNC_END,
                        token = token
                    )
                    if (measuredSeqRead == null) {
                        measuredSeqRead = BenchmarkEngine.runSequentialRead(
                            backend = backend,
                            segmentNames = listOf(probeName),
                            blockSizeBytes = 1_048_576,
                            thermalProvider = thermalProvider,
                            token = token,
                            startNs = StorageIOUtil.monotonicNanos(),
                            onSample = {}
                        )
                    }
                    val r4kR = BenchmarkEngine.runRandom4K(
                        backend = backend,
                        name = probeName,
                        fileBytes = probeBytes,
                        blockSize = 4096,
                        isWrite = false,
                        queueDepth = 4,
                        durationSeconds = 2.0,
                        syncPolicy = SyncPolicy.NONE,
                        token = token,
                        onTick = { _, _ -> }
                    )
                    val r4kW = BenchmarkEngine.runRandom4K(
                        backend = backend,
                        name = probeName,
                        fileBytes = probeBytes,
                        blockSize = 4096,
                        isWrite = true,
                        queueDepth = 4,
                        durationSeconds = 2.0,
                        syncPolicy = SyncPolicy.FDATASYNC_END,
                        token = token,
                        onTick = { _, _ -> }
                    )
                    measured4KRead = r4kR.iops
                    measured4KWrite = r4kW.iops
                } finally {
                    backend.deleteFile(probeName)
                }
            }

            val buffer = AlignedDirectBuffer(chunkBytes)
            buffer.fillHighEntropy(StorageIOUtil.monotonicNanos() xor 0x55AA33CCL)

            val t0 = StorageIOUtil.monotonicNanos()
            var lastSampleNs = t0
            var bytesSinceLastSample = 0L
            var totalWritten = 0L
            val activeSegments = ArrayDeque<Pair<String, Long>>()
            var activeBytes = 0L
            val windowCapBytes = (config.rollingWindowGB * 1_000_000_000.0).toLong()

            val samples = mutableListOf<SpeedSample>()
            var peakMBps = 0.0
            var minMBps = Double.MAX_VALUE
            var peakThermal = thermalProvider()
            var stoppedForThermal = false
            var segIndex = 0
            var saltCounter = 1L

            val sampleByteInterval = max(16L * 1_048_576L, min(128L * 1_048_576L, effectiveTargetBytes / 180L))

            while (totalWritten < effectiveTargetBytes) {
                StorageIOUtil.checkCancel(token)

                val thermal = thermalProvider()
                if (thermal > peakThermal) peakThermal = thermal
                if (config.pauseOnCriticalThermal && thermal >= 3 && samples.size >= 8) {
                    stoppedForThermal = true
                    break
                }

                val segTarget = min(segmentCapBytes, effectiveTargetBytes - totalWritten)
                val segName = "fg_stress_$segIndex.tmp"
                segIndex++

                var segWritten = 0L
                backend.openFile(segName, FileOpenMode.WRITE_CREATE_TRUNCATE, config.syncPolicy).use { handle ->
                    while (segWritten < segTarget) {
                        StorageIOUtil.checkCancel(token)
                        val curThermal = thermalProvider()
                        if (curThermal > peakThermal) peakThermal = curThermal
                        if (config.pauseOnCriticalThermal && curThermal >= 3 && samples.size >= 8) {
                            stoppedForThermal = true
                            break
                        }

                        val toWrite = min(chunkBytes.toLong(), segTarget - segWritten).toInt()
                        buffer.stampPageSalts(saltCounter)
                        val opStart = StorageIOUtil.monotonicNanos()
                        handle.writeChunk(buffer, toWrite)
                        val opEnd = StorageIOUtil.monotonicNanos()

                        saltCounter++
                        segWritten += toWrite
                        totalWritten += toWrite
                        bytesSinceLastSample += toWrite

                        val dtSample = (opEnd - lastSampleNs) / 1e9
                        if (bytesSinceLastSample >= sampleByteInterval || dtSample >= 0.35) {
                            val safeDt = max(0.001, dtSample)
                            val inst = (bytesSinceLastSample / 1_048_576.0) / safeDt
                            val totalDt = max(0.001, (opEnd - t0) / 1e9)
                            val avg = (totalWritten / 1_048_576.0) / totalDt
                            val writtenGB = totalWritten / 1_000_000_000.0
                            val latMs = (opEnd - opStart) / 1e6

                            if (inst > peakMBps) peakMBps = inst
                            if (inst < minMBps) minMBps = inst

                            val sample = SpeedSample(
                                elapsedSeconds = totalDt,
                                writtenGB = writtenGB,
                                instantMBps = inst,
                                rollingAvgMBps = avg,
                                thermalLevel = curThermal,
                                latencyMs = latMs
                            )
                            samples += sample

                            onProgress(
                                StressProgress(
                                    writtenGB = writtenGB,
                                    targetGB = effectiveTargetBytes / 1_000_000_000.0,
                                    instantMBps = inst,
                                    rollingAvgMBps = avg,
                                    peakMBps = peakMBps,
                                    samples = BenchmarkEngine.downsampleSamples(samples, 300),
                                    thermalLevel = curThermal,
                                    statusMessage = if (config.rollingWindowMode) "滚动窗口持续写入（热耐力）..." else "持续全分配写入（探测 SLC 拐点）..."
                                )
                            )

                            lastSampleNs = opEnd
                            bytesSinceLastSample = 0L
                        }
                    }
                    handle.sync(config.syncPolicy)
                }

                activeSegments.addLast(segName to segWritten)
                activeBytes += segWritten

                if (config.rollingWindowMode) {
                    while (activeBytes > windowCapBytes && activeSegments.size > 1) {
                        val oldest = activeSegments.removeFirst()
                        backend.deleteFile(oldest.first)
                        activeBytes -= oldest.second
                    }
                }

                if (stoppedForThermal) break
            }

            val duration = max(0.001, (StorageIOUtil.monotonicNanos() - t0) / 1e9)
            val totalWrittenGB = totalWritten / 1_000_000_000.0
            val avgMBps = (totalWritten / 1_048_576.0) / duration
            val storedSamples = BenchmarkEngine.downsampleSamples(samples, 1000)

            val slcAnalysis = SLCCacheAnalyzer.analyze(storedSamples)
            val nandReport = NandTypeInferencer.infer(
                slcAnalysis = slcAnalysis,
                totalWrittenGB = totalWrittenGB,
                seqReadMBps = measuredSeqRead,
                random4KWriteIOPS = measured4KWrite,
                random4KReadIOPS = measured4KRead,
                freeCapacityGB = metadata.availableGB,
                isExternal = !metadata.isInternal,
                fileSystemType = metadata.fileSystemType
            )

            StressTestResult(
                config = config,
                samples = storedSamples,
                totalWrittenGB = totalWrittenGB,
                durationSeconds = duration,
                peakMBps = peakMBps,
                averageMBps = avgMBps,
                minMBps = if (minMBps == Double.MAX_VALUE) 0.0 else minMBps,
                peakThermalLevel = peakThermal,
                stoppedForThermal = stoppedForThermal,
                slcAnalysis = slcAnalysis,
                nandReport = nandReport
            )
        } finally {
            backend.cleanupTempDir()
        }
    }
}
