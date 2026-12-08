package com.starryskyehk.flashgauge.engine

import com.starryskyehk.flashgauge.model.BenchmarkConfig
import com.starryskyehk.flashgauge.model.BenchmarkRunResult
import com.starryskyehk.flashgauge.model.BenchmarkWorkload
import com.starryskyehk.flashgauge.model.IODirection
import com.starryskyehk.flashgauge.model.Random4KMetric
import com.starryskyehk.flashgauge.model.SpeedSample
import com.starryskyehk.flashgauge.model.SyncPolicy
import com.starryskyehk.flashgauge.model.VolumeMetadata
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class BenchmarkProgress(
    val phaseName: String,
    val currentRound: Int,
    val totalRounds: Int,
    val fractionCompleted: Double,
    val liveMBps: Double,
    val liveIOPS: Double,
    val recentSamples: List<SpeedSample>,
    val thermalLevel: Int
)

object BenchmarkEngine {
    suspend fun run(
        backend: StorageBackend,
        metadata: VolumeMetadata,
        rawConfig: BenchmarkConfig,
        thermalProvider: () -> Int,
        token: CancellationToken,
        onProgress: (BenchmarkProgress) -> Unit
    ): BenchmarkRunResult = withContext(Dispatchers.IO) {
        val config = rawConfig.clamped()
        if (metadata.isReadOnly && config.direction != IODirection.READ_ONLY) {
            throw StorageIOException.ReadOnlyVolume()
        }

        val startNs = StorageIOUtil.monotonicNanos()
        val initialThermal = thermalProvider()
        var peakThermal = initialThermal

        val neededSeqBytes = config.sequentialFileSizeMB.toLong() * 1_048_576L
        val neededRandBytes = config.randomFileSizeMB.toLong() * 1_048_576L
        val maxNeeded = max(
            if (config.workload == BenchmarkWorkload.RANDOM_4K_ONLY) 0L else neededSeqBytes,
            if (config.workload == BenchmarkWorkload.SEQUENTIAL_ONLY) 0L else neededRandBytes
        )

        if (!metadata.isReadOnly) {
            val safetyReserve = if (metadata.isInternal) 1_000_000_000L else 128_000_000L
            val (_, avail) = backend.capacityInfo()
            if (avail > 0 && maxNeeded + safetyReserve > avail) {
                throw StorageIOException.InsufficientSpace(maxNeeded + safetyReserve, avail)
            }
            backend.prepareTempDir()
        }

        try {
            val timelineSamples = mutableListOf<SpeedSample>()
            val seqWriteSamples = mutableListOf<Double>()
            val seqReadSamples = mutableListOf<Double>()
            val mixedSamples = mutableListOf<Double>()

            val r4kWriteQ1Iops = mutableListOf<Double>()
            val r4kWriteQ1Mbps = mutableListOf<Double>()
            val r4kWriteQ1Lat = mutableListOf<Double>()

            val r4kReadQ1Iops = mutableListOf<Double>()
            val r4kReadQ1Mbps = mutableListOf<Double>()
            val r4kReadQ1Lat = mutableListOf<Double>()

            val r4kWriteHighIops = mutableListOf<Double>()
            val r4kWriteHighMbps = mutableListOf<Double>()
            val r4kWriteHighLat = mutableListOf<Double>()

            val r4kReadHighIops = mutableListOf<Double>()
            val r4kReadHighMbps = mutableListOf<Double>()
            val r4kReadHighLat = mutableListOf<Double>()

            val highQD = max(2, config.randomQueueDepth)
            val includeHighQD = config.runHighQDComparison && config.randomQueueDepth > 1
            val totalRounds = config.repeatCount
            val includeSeq = config.workload == BenchmarkWorkload.FULL_SUITE || config.workload == BenchmarkWorkload.SEQUENTIAL_ONLY
            val includeRand = config.workload == BenchmarkWorkload.FULL_SUITE || config.workload == BenchmarkWorkload.RANDOM_4K_ONLY
            val includeMixed = config.workload == BenchmarkWorkload.MIXED_IO

            var stepsPerRound = 0
            if (includeSeq) stepsPerRound += if (config.direction == IODirection.WRITE_AND_READ) 2 else 1
            if (includeMixed) stepsPerRound += 1
            if (includeRand) {
                val dirCount = if (config.direction == IODirection.WRITE_AND_READ) 2 else 1
                stepsPerRound += dirCount * (if (includeHighQD) 2 else 1)
            }
            stepsPerRound = max(stepsPerRound, 1)

            val totalSteps = (if (config.warmupPass) 1 else 0) * stepsPerRound + totalRounds * stepsPerRound
            var completedSteps = 0

            fun emitProgress(phase: String, round: Int, stepFraction: Double, liveMBps: Double, liveIOPS: Double) {
                val t = thermalProvider()
                if (t > peakThermal) peakThermal = t
                val overall = min(1.0, (completedSteps + stepFraction) / max(totalSteps, 1).toDouble())
                onProgress(
                    BenchmarkProgress(
                        phaseName = phase,
                        currentRound = max(1, round),
                        totalRounds = totalRounds,
                        fractionCompleted = overall,
                        liveMBps = liveMBps,
                        liveIOPS = liveIOPS,
                        recentSamples = timelineSamples.takeLast(120),
                        thermalLevel = t
                    )
                )
            }

            if (config.warmupPass && !metadata.isReadOnly) {
                StorageIOUtil.checkCancel(token)
                emitProgress("预热轮次（不计入统计）", 0, 0.2, 0.0, 0.0)
                val warmRes = runSequentialWrite(
                    backend = backend,
                    namePrefix = "fg_warmup",
                    totalBytes = min(neededSeqBytes, 128L * 1_048_576L),
                    blockSizeBytes = config.sequentialBlockSizeKB * 1024,
                    syncPolicy = config.syncPolicy,
                    isFAT32 = metadata.isFAT32Limited,
                    thermalProvider = thermalProvider,
                    token = token,
                    startNs = startNs,
                    onSample = {}
                )
                warmRes.segmentNames.forEach { backend.deleteFile(it) }
                completedSteps += stepsPerRound
            }

            for (round in 1..totalRounds) {
                StorageIOUtil.checkCancel(token)

                if (includeSeq) {
                    if (!metadata.isReadOnly) {
                        val seqBase = "fg_seq_r$round"
                        var createdSegments = emptyList<String>()
                        try {
                            if (config.direction == IODirection.WRITE_AND_READ || config.direction == IODirection.WRITE_ONLY) {
                                StorageIOUtil.checkCancel(token)
                                val wOut = runSequentialWrite(
                                    backend = backend,
                                    namePrefix = seqBase,
                                    totalBytes = neededSeqBytes,
                                    blockSizeBytes = config.sequentialBlockSizeKB * 1024,
                                    syncPolicy = config.syncPolicy,
                                    isFAT32 = metadata.isFAT32Limited,
                                    thermalProvider = thermalProvider,
                                    token = token,
                                    startNs = startNs
                                ) { sample ->
                                    timelineSamples += sample
                                    emitProgress("顺序写入 (第 $round/$totalRounds 轮)", round, 0.5, sample.instantMBps, 0.0)
                                }
                                createdSegments = wOut.segmentNames
                                seqWriteSamples += wOut.mbps
                                completedSteps += 1
                            } else {
                                emitProgress("准备只读测试文件...", round, 0.1, 0.0, 0.0)
                                val prep = runSequentialWrite(
                                    backend = backend,
                                    namePrefix = seqBase,
                                    totalBytes = neededSeqBytes,
                                    blockSizeBytes = max(1024 * 1024, config.sequentialBlockSizeKB * 1024),
                                    syncPolicy = SyncPolicy.FDATASYNC_END,
                                    isFAT32 = metadata.isFAT32Limited,
                                    thermalProvider = thermalProvider,
                                    token = token,
                                    startNs = startNs,
                                    onSample = {}
                                )
                                createdSegments = prep.segmentNames
                            }

                            if (config.direction == IODirection.WRITE_AND_READ || config.direction == IODirection.READ_ONLY) {
                                StorageIOUtil.checkCancel(token)
                                val rMbps = runSequentialRead(
                                    backend = backend,
                                    segmentNames = createdSegments,
                                    blockSizeBytes = config.sequentialBlockSizeKB * 1024,
                                    thermalProvider = thermalProvider,
                                    token = token,
                                    startNs = startNs
                                ) { sample ->
                                    timelineSamples += sample
                                    emitProgress("顺序读取 (第 $round/$totalRounds 轮)", round, 0.5, sample.instantMBps, 0.0)
                                }
                                seqReadSamples += rMbps
                                completedSteps += 1
                            }
                        } finally {
                            createdSegments.forEach { backend.deleteFile(it) }
                        }
                    } else {
                        val roHandle = backend.findLargestReadableFile(4L * 1_048_576L)
                            ?: throw StorageIOException.ReadOnlyVolume()
                        roHandle.use { handle ->
                            val rMbps = runSequentialReadHandle(
                                handles = listOf(handle),
                                blockSizeBytes = config.sequentialBlockSizeKB * 1024,
                                thermalProvider = thermalProvider,
                                token = token,
                                startNs = startNs
                            ) { sample ->
                                timelineSamples += sample
                                emitProgress("只读卷顺序读取 (第 $round/$totalRounds 轮)", round, 0.5, sample.instantMBps, 0.0)
                            }
                            seqReadSamples += rMbps
                            completedSteps += 1
                        }
                    }
                }

                if (includeMixed && !metadata.isReadOnly) {
                    StorageIOUtil.checkCancel(token)
                    val mixName = "fg_mix_r$round.tmp"
                    try {
                        val mixMbps = runMixedWorkload(
                            backend = backend,
                            name = mixName,
                            totalBytes = min(neededSeqBytes, 512L * 1_048_576L),
                            blockSizeBytes = max(64 * 1024, config.sequentialBlockSizeKB * 1024),
                            readRatio = config.mixedReadRatio,
                            syncPolicy = config.syncPolicy,
                            thermalProvider = thermalProvider,
                            token = token,
                            startNs = startNs
                        ) { sample ->
                            timelineSamples += sample
                            emitProgress("混合读写 70/30 (第 $round/$totalRounds 轮)", round, 0.5, sample.instantMBps, 0.0)
                        }
                        mixedSamples += mixMbps
                        completedSteps += 1
                    } finally {
                        backend.deleteFile(mixName)
                    }
                }

                if (includeRand) {
                    if (!metadata.isReadOnly) {
                        val randName = "fg_rand4k_r$round.tmp"
                        try {
                            emitProgress("准备 4K 随机测试区...", round, 0.1, 0.0, 0.0)
                            StorageIOUtil.preallocateOrWriteFile(
                                backend = backend,
                                name = randName,
                                byteCount = neededRandBytes,
                                chunkSize = 2 * 1_048_576,
                                syncPolicy = SyncPolicy.FDATASYNC_END,
                                seed = round.toLong() * 0x517CC1B727220A95L,
                                token = token
                            )

                            if (config.direction == IODirection.WRITE_AND_READ || config.direction == IODirection.WRITE_ONLY) {
                                StorageIOUtil.checkCancel(token)
                                val q1 = runRandom4K(
                                    backend = backend,
                                    name = randName,
                                    fileBytes = neededRandBytes,
                                    blockSize = config.randomBlockSizeBytes,
                                    isWrite = true,
                                    queueDepth = 1,
                                    durationSeconds = config.randomDurationSeconds,
                                    syncPolicy = config.syncPolicy,
                                    token = token
                                ) { iops, mbps ->
                                    emitProgress("随机 4K 写入 Q1 (第 $round/$totalRounds 轮)", round, 0.5, mbps, iops)
                                }
                                r4kWriteQ1Iops += q1.iops
                                r4kWriteQ1Mbps += q1.mbps
                                r4kWriteQ1Lat += q1.latenciesUs
                                completedSteps += 1

                                if (includeHighQD) {
                                    StorageIOUtil.checkCancel(token)
                                    val qH = runRandom4K(
                                        backend = backend,
                                        name = randName,
                                        fileBytes = neededRandBytes,
                                        blockSize = config.randomBlockSizeBytes,
                                        isWrite = true,
                                        queueDepth = highQD,
                                        durationSeconds = config.randomDurationSeconds,
                                        syncPolicy = config.syncPolicy,
                                        token = token
                                    ) { iops, mbps ->
                                        emitProgress("随机 4K 写入 Q$highQD (第 $round/$totalRounds 轮)", round, 0.5, mbps, iops)
                                    }
                                    r4kWriteHighIops += qH.iops
                                    r4kWriteHighMbps += qH.mbps
                                    r4kWriteHighLat += qH.latenciesUs
                                    completedSteps += 1
                                }
                            }

                            if (config.direction == IODirection.WRITE_AND_READ || config.direction == IODirection.READ_ONLY) {
                                StorageIOUtil.checkCancel(token)
                                val q1 = runRandom4K(
                                    backend = backend,
                                    name = randName,
                                    fileBytes = neededRandBytes,
                                    blockSize = config.randomBlockSizeBytes,
                                    isWrite = false,
                                    queueDepth = 1,
                                    durationSeconds = config.randomDurationSeconds,
                                    syncPolicy = config.syncPolicy,
                                    token = token
                                ) { iops, mbps ->
                                    emitProgress("随机 4K 读取 Q1 (第 $round/$totalRounds 轮)", round, 0.5, mbps, iops)
                                }
                                r4kReadQ1Iops += q1.iops
                                r4kReadQ1Mbps += q1.mbps
                                r4kReadQ1Lat += q1.latenciesUs
                                completedSteps += 1

                                if (includeHighQD) {
                                    StorageIOUtil.checkCancel(token)
                                    val qH = runRandom4K(
                                        backend = backend,
                                        name = randName,
                                        fileBytes = neededRandBytes,
                                        blockSize = config.randomBlockSizeBytes,
                                        isWrite = false,
                                        queueDepth = highQD,
                                        durationSeconds = config.randomDurationSeconds,
                                        syncPolicy = config.syncPolicy,
                                        token = token
                                    ) { iops, mbps ->
                                        emitProgress("随机 4K 读取 Q$highQD (第 $round/$totalRounds 轮)", round, 0.5, mbps, iops)
                                    }
                                    r4kReadHighIops += qH.iops
                                    r4kReadHighMbps += qH.mbps
                                    r4kReadHighLat += qH.latenciesUs
                                    completedSteps += 1
                                }
                            }
                        } finally {
                            backend.deleteFile(randName)
                        }
                    } else {
                        val roHandle = backend.findLargestReadableFile(4L * 1_048_576L)
                        if (roHandle != null) {
                            roHandle.use { handle ->
                                val q1 = runRandom4KOnHandle(
                                    baseHandle = handle,
                                    fileBytes = handle.byteSize,
                                    blockSize = config.randomBlockSizeBytes,
                                    isWrite = false,
                                    queueDepth = 1,
                                    durationSeconds = config.randomDurationSeconds,
                                    syncPolicy = SyncPolicy.NONE,
                                    token = token
                                ) { iops, mbps ->
                                    emitProgress("只读卷随机 4K 读取 Q1 (第 $round/$totalRounds 轮)", round, 0.5, mbps, iops)
                                }
                                r4kReadQ1Iops += q1.iops
                                r4kReadQ1Mbps += q1.mbps
                                r4kReadQ1Lat += q1.latenciesUs
                                completedSteps += 1
                            }
                        }
                    }
                }

                if (round < totalRounds && config.cooldownSeconds > 0.0) {
                    StorageIOUtil.sleepInterruptibly(config.cooldownSeconds, token)
                }
            }

            val seqWStat = if (seqWriteSamples.isEmpty()) null else StatisticsCalculator.summarize(seqWriteSamples)
            val seqRStat = if (seqReadSamples.isEmpty()) null else StatisticsCalculator.summarize(seqReadSamples)
            val mixedStat = if (mixedSamples.isEmpty()) null else StatisticsCalculator.summarize(mixedSamples)

            val r4kWQ1 = if (r4kWriteQ1Iops.isEmpty()) null else Random4KMetric(
                queueDepth = 1,
                iops = StatisticsCalculator.summarize(r4kWriteQ1Iops),
                mbps = StatisticsCalculator.summarize(r4kWriteQ1Mbps),
                latency = StatisticsCalculator.latencyStats(r4kWriteQ1Lat)
            )
            val r4kRQ1 = if (r4kReadQ1Iops.isEmpty()) null else Random4KMetric(
                queueDepth = 1,
                iops = StatisticsCalculator.summarize(r4kReadQ1Iops),
                mbps = StatisticsCalculator.summarize(r4kReadQ1Mbps),
                latency = StatisticsCalculator.latencyStats(r4kReadQ1Lat)
            )
            val r4kWH = if (r4kWriteHighIops.isEmpty()) null else Random4KMetric(
                queueDepth = highQD,
                iops = StatisticsCalculator.summarize(r4kWriteHighIops),
                mbps = StatisticsCalculator.summarize(r4kWriteHighMbps),
                latency = StatisticsCalculator.latencyStats(r4kWriteHighLat)
            )
            val r4kRH = if (r4kReadHighIops.isEmpty()) null else Random4KMetric(
                queueDepth = highQD,
                iops = StatisticsCalculator.summarize(r4kReadHighIops),
                mbps = StatisticsCalculator.summarize(r4kReadHighMbps),
                latency = StatisticsCalculator.latencyStats(r4kReadHighLat)
            )

            val diagnosis = StatisticsCalculator.diagnoseVariance(
                primarySummary = seqWStat ?: r4kWQ1?.iops ?: mixedStat,
                secondarySummary = seqRStat ?: r4kRQ1?.iops,
                initialThermal = initialThermal,
                peakThermal = peakThermal
            )

            val durationSec = (StorageIOUtil.monotonicNanos() - startNs) / 1e9
            emitProgress("测速完成", totalRounds, 1.0, 0.0, 0.0)

            BenchmarkRunResult(
                config = config,
                seqWrite = seqWStat,
                seqRead = seqRStat,
                mixed = mixedStat,
                random4KWriteQ1 = r4kWQ1,
                random4KReadQ1 = r4kRQ1,
                random4KWriteHighQD = r4kWH,
                random4KReadHighQD = r4kRH,
                timelineSamples = downsampleSamples(timelineSamples, 400),
                initialThermalLevel = initialThermal,
                peakThermalLevel = peakThermal,
                stabilityDiagnosis = diagnosis,
                totalDurationSeconds = durationSec
            )
        } finally {
            if (!metadata.isReadOnly) {
                backend.cleanupTempDir()
            }
        }
    }

    data class SeqWriteOutput(val mbps: Double, val segmentNames: List<String>)

    fun runSequentialWrite(
        backend: StorageBackend,
        namePrefix: String,
        totalBytes: Long,
        blockSizeBytes: Int,
        syncPolicy: SyncPolicy,
        isFAT32: Boolean,
        thermalProvider: () -> Int,
        token: CancellationToken,
        startNs: Long,
        onSample: (SpeedSample) -> Unit
    ): SeqWriteOutput {
        val maxSegBytes = if (isFAT32) 1_536L * 1_048_576L else 2_048L * 1_048_576L
        val safeBlock = max(4096, blockSizeBytes)
        val buffer = AlignedDirectBuffer(safeBlock)
        buffer.fillHighEntropy(StorageIOUtil.monotonicNanos() xor 0xA5A55A5AL)

        val segNames = mutableListOf<String>()
        var remaining = totalBytes
        var segIdx = 0
        var saltCounter = 1L

        val t0 = StorageIOUtil.monotonicNanos()
        var lastSampleNs = t0
        var bytesSinceLastSample = 0L
        var totalWritten = 0L

        while (remaining > 0) {
            StorageIOUtil.checkCancel(token)
            val segSize = min(remaining, maxSegBytes)
            val segName = "${namePrefix}_s$segIdx.tmp"
            segNames += segName

            backend.openFile(segName, FileOpenMode.WRITE_CREATE_TRUNCATE, syncPolicy).use { handle ->
                var segRem = segSize
                while (segRem > 0) {
                    StorageIOUtil.checkCancel(token)
                    val chunk = min(safeBlock.toLong(), segRem).toInt()
                    buffer.stampPageSalts(saltCounter)
                    handle.writeChunk(buffer, chunk)
                    saltCounter++
                    segRem -= chunk
                    totalWritten += chunk
                    bytesSinceLastSample += chunk

                    val now = StorageIOUtil.monotonicNanos()
                    val dtSample = (now - lastSampleNs) / 1e9
                    if (dtSample >= 0.25) {
                        val dtTotal = max(0.001, (now - t0) / 1e9)
                        val inst = (bytesSinceLastSample / 1_048_576.0) / dtSample
                        val avg = (totalWritten / 1_048_576.0) / dtTotal
                        onSample(
                            SpeedSample(
                                elapsedSeconds = (now - startNs) / 1e9,
                                writtenGB = totalWritten / 1_000_000_000.0,
                                instantMBps = inst,
                                rollingAvgMBps = avg,
                                thermalLevel = thermalProvider()
                            )
                        )
                        lastSampleNs = now
                        bytesSinceLastSample = 0L
                    }
                }
                handle.sync(syncPolicy)
            }
            remaining -= segSize
            segIdx++
        }

        val elapsed = max(0.0001, (StorageIOUtil.monotonicNanos() - t0) / 1e9)
        val mbps = (totalWritten / 1_048_576.0) / elapsed
        return SeqWriteOutput(mbps, segNames)
    }

    fun runSequentialRead(
        backend: StorageBackend,
        segmentNames: List<String>,
        blockSizeBytes: Int,
        thermalProvider: () -> Int,
        token: CancellationToken,
        startNs: Long,
        onSample: (SpeedSample) -> Unit
    ): Double {
        val safeBlock = max(4096, blockSizeBytes)
        val buffer = AlignedDirectBuffer(safeBlock)
        val t0 = StorageIOUtil.monotonicNanos()
        var lastSampleNs = t0
        var bytesSinceLastSample = 0L
        var totalRead = 0L

        for (segName in segmentNames) {
            StorageIOUtil.checkCancel(token)
            backend.openFile(segName, FileOpenMode.READ_ONLY, SyncPolicy.NONE).use { handle ->
                while (true) {
                    StorageIOUtil.checkCancel(token)
                    val n = handle.readChunk(buffer, safeBlock)
                    if (n <= 0) break
                    totalRead += n
                    bytesSinceLastSample += n

                    val now = StorageIOUtil.monotonicNanos()
                    val dtSample = (now - lastSampleNs) / 1e9
                    if (dtSample >= 0.25) {
                        val dtTotal = max(0.001, (now - t0) / 1e9)
                        val inst = (bytesSinceLastSample / 1_048_576.0) / dtSample
                        val avg = (totalRead / 1_048_576.0) / dtTotal
                        onSample(
                            SpeedSample(
                                elapsedSeconds = (now - startNs) / 1e9,
                                writtenGB = totalRead / 1_000_000_000.0,
                                instantMBps = inst,
                                rollingAvgMBps = avg,
                                thermalLevel = thermalProvider()
                            )
                        )
                        lastSampleNs = now
                        bytesSinceLastSample = 0L
                    }
                }
            }
        }

        val elapsed = max(0.0001, (StorageIOUtil.monotonicNanos() - t0) / 1e9)
        return (totalRead / 1_048_576.0) / elapsed
    }

    private fun runSequentialReadHandle(
        handles: List<NativeFileHandle>,
        blockSizeBytes: Int,
        thermalProvider: () -> Int,
        token: CancellationToken,
        startNs: Long,
        onSample: (SpeedSample) -> Unit
    ): Double {
        val safeBlock = max(4096, blockSizeBytes)
        val buffer = AlignedDirectBuffer(safeBlock)
        val t0 = StorageIOUtil.monotonicNanos()
        var lastSampleNs = t0
        var bytesSinceLastSample = 0L
        var totalRead = 0L

        for (handle in handles) {
            while (true) {
                StorageIOUtil.checkCancel(token)
                val n = handle.readChunk(buffer, safeBlock)
                if (n <= 0) break
                totalRead += n
                bytesSinceLastSample += n

                val now = StorageIOUtil.monotonicNanos()
                val dtSample = (now - lastSampleNs) / 1e9
                if (dtSample >= 0.25) {
                    val dtTotal = max(0.001, (now - t0) / 1e9)
                    val inst = (bytesSinceLastSample / 1_048_576.0) / dtSample
                    val avg = (totalRead / 1_048_576.0) / dtTotal
                    onSample(
                        SpeedSample(
                            elapsedSeconds = (now - startNs) / 1e9,
                            writtenGB = totalRead / 1_000_000_000.0,
                            instantMBps = inst,
                            rollingAvgMBps = avg,
                            thermalLevel = thermalProvider()
                        )
                    )
                    lastSampleNs = now
                    bytesSinceLastSample = 0L
                }
            }
        }
        val elapsed = max(0.0001, (StorageIOUtil.monotonicNanos() - t0) / 1e9)
        return (totalRead / 1_048_576.0) / elapsed
    }

    private fun runMixedWorkload(
        backend: StorageBackend,
        name: String,
        totalBytes: Long,
        blockSizeBytes: Int,
        readRatio: Double,
        syncPolicy: SyncPolicy,
        thermalProvider: () -> Int,
        token: CancellationToken,
        startNs: Long,
        onSample: (SpeedSample) -> Unit
    ): Double {
        StorageIOUtil.preallocateOrWriteFile(
            backend = backend,
            name = name,
            byteCount = totalBytes,
            chunkSize = 1_048_576,
            syncPolicy = SyncPolicy.FDATASYNC_END,
            token = token
        )

        val safeBlock = max(4096, blockSizeBytes)
        val blockCount = max(1, (totalBytes / safeBlock).toInt())
        val buffer = AlignedDirectBuffer(safeBlock)
        buffer.fillHighEntropy(0x1122334455667788L)

        val prng = SplitMix64(StorageIOUtil.monotonicNanos() xor 0x7777L)
        val operations = max(64, blockCount)
        val t0 = StorageIOUtil.monotonicNanos()
        var lastSampleNs = t0
        var bytesSinceLastSample = 0L
        var totalMoved = 0L

        backend.openFile(name, FileOpenMode.READ_WRITE, syncPolicy).use { handle ->
            for (idx in 0 until operations) {
                StorageIOUtil.checkCancel(token)
                val slot = prng.nextInt(blockCount)
                val offset = slot.toLong() * safeBlock
                val isRead = ((prng.next() ushr 1) % 1000L) / 1000.0 < readRatio
                if (isRead) {
                    handle.preadChunk(buffer, safeBlock, offset)
                } else {
                    buffer.stampPageSalts(idx.toLong())
                    handle.pwriteChunk(buffer, safeBlock, offset)
                }
                totalMoved += safeBlock
                bytesSinceLastSample += safeBlock

                val now = StorageIOUtil.monotonicNanos()
                val dtSample = (now - lastSampleNs) / 1e9
                if (dtSample >= 0.25) {
                    val dtTotal = max(0.001, (now - t0) / 1e9)
                    val inst = (bytesSinceLastSample / 1_048_576.0) / dtSample
                    val avg = (totalMoved / 1_048_576.0) / dtTotal
                    onSample(
                        SpeedSample(
                            elapsedSeconds = (now - startNs) / 1e9,
                            writtenGB = totalMoved / 1_000_000_000.0,
                            instantMBps = inst,
                            rollingAvgMBps = avg,
                            thermalLevel = thermalProvider()
                        )
                    )
                    lastSampleNs = now
                    bytesSinceLastSample = 0L
                }
            }
            handle.sync(syncPolicy)
        }

        val elapsed = max(0.0001, (StorageIOUtil.monotonicNanos() - t0) / 1e9)
        return (totalMoved / 1_048_576.0) / elapsed
    }

    data class Random4KRawOutput(
        val iops: Double,
        val mbps: Double,
        val latenciesUs: List<Double>
    )

    fun runRandom4K(
        backend: StorageBackend,
        name: String,
        fileBytes: Long,
        blockSize: Int,
        isWrite: Boolean,
        queueDepth: Int,
        durationSeconds: Double,
        syncPolicy: SyncPolicy,
        token: CancellationToken,
        onTick: (Double, Double) -> Unit
    ): Random4KRawOutput {
        val openMode = if (isWrite) FileOpenMode.READ_WRITE else FileOpenMode.READ_ONLY
        return backend.openFile(name, openMode, syncPolicy).use { baseHandle ->
            runRandom4KOnHandle(
                baseHandle = baseHandle,
                fileBytes = fileBytes,
                blockSize = blockSize,
                isWrite = isWrite,
                queueDepth = queueDepth,
                durationSeconds = durationSeconds,
                syncPolicy = syncPolicy,
                token = token,
                onTick = onTick
            )
        }
    }

    private fun runRandom4KOnHandle(
        baseHandle: NativeFileHandle,
        fileBytes: Long,
        blockSize: Int,
        isWrite: Boolean,
        queueDepth: Int,
        durationSeconds: Double,
        syncPolicy: SyncPolicy,
        token: CancellationToken,
        onTick: (Double, Double) -> Unit
    ): Random4KRawOutput {
        val safeBlock = max(4096, blockSize)
        val slotCount = max(1, (fileBytes / safeBlock).toInt())
        val workers = queueDepth.coerceIn(1, 32)
        val openMode = if (isWrite) FileOpenMode.READ_WRITE else FileOpenMode.READ_ONLY

        val startNs = StorageIOUtil.monotonicNanos()
        val deadlineNs = startNs + (durationSeconds * 1_000_000_000.0).toLong()

        val totalOps = AtomicLong(0L)
        val latLock = Any()
        val totalLatenciesUs = ArrayList<Double>(4096)
        val capturedError = AtomicReference<Throwable?>(null)

        val latch = CountDownLatch(workers)
        val pool = Executors.newFixedThreadPool(workers)

        try {
            for (workerIdx in 0 until workers) {
                pool.submit {
                    try {
                        val handle = if (workerIdx == 0) baseHandle else baseHandle.duplicateForWorker(openMode, syncPolicy)
                        try {
                            val buf = AlignedDirectBuffer(safeBlock)
                            if (isWrite) {
                                buf.fillHighEntropy((workerIdx + 1).toLong() * 0x9E3779B9L)
                            }
                            val prng = SplitMix64((StorageIOUtil.monotonicNanos() xor (workerIdx.toLong() * 1315423911L)) or 1L)
                            var localOps = 0L
                            val localLats = ArrayList<Double>(512)
                            var sampleStride = 0

                            while (StorageIOUtil.monotonicNanos() < deadlineNs) {
                                StorageIOUtil.checkCancel(token)
                                val slot = prng.nextInt(slotCount)
                                val offset = slot.toLong() * safeBlock
                                val opStart = StorageIOUtil.monotonicNanos()
                                if (isWrite) {
                                    buf.stampPageSalts(localOps + (workerIdx.toLong() shl 32))
                                    handle.pwriteChunk(buf, safeBlock, offset)
                                } else {
                                    handle.preadChunk(buf, safeBlock, offset)
                                }
                                val opEnd = StorageIOUtil.monotonicNanos()
                                localOps++
                                totalOps.incrementAndGet()
                                sampleStride++
                                if (sampleStride >= 4 || localLats.size < 256) {
                                    sampleStride = 0
                                    if (localLats.size < 2500) {
                                        localLats += (opEnd - opStart) / 1000.0
                                    }
                                }
                            }

                            if (isWrite && (syncPolicy == SyncPolicy.FDATASYNC_END || syncPolicy == SyncPolicy.FSYNC_END)) {
                                handle.sync(syncPolicy)
                            }

                            synchronized(latLock) {
                                totalLatenciesUs.addAll(localLats)
                            }
                        } finally {
                            if (workerIdx != 0) handle.close()
                        }
                    } catch (t: Throwable) {
                        capturedError.compareAndSet(null, t)
                    } finally {
                        latch.countDown()
                    }
                }
            }

            while (!latch.await(250, TimeUnit.MILLISECONDS)) {
                if (token.isCancelled) break
                val elapsed = max(0.1, (StorageIOUtil.monotonicNanos() - startNs) / 1e9)
                val opsNow = totalOps.get().toDouble()
                val estIops = opsNow / elapsed
                val estMbps = (opsNow * safeBlock / 1_048_576.0) / elapsed
                onTick(estIops, estMbps)
            }
            latch.await()
        } finally {
            pool.shutdownNow()
        }

        capturedError.get()?.let { throw it }
        StorageIOUtil.checkCancel(token)

        val elapsed = max(0.001, (StorageIOUtil.monotonicNanos() - startNs) / 1e9)
        val ops = totalOps.get().toDouble()
        val iops = ops / elapsed
        val mbps = (ops * safeBlock / 1_048_576.0) / elapsed
        onTick(iops, mbps)
        return Random4KRawOutput(iops, mbps, totalLatenciesUs)
    }

    fun downsampleSamples(samples: List<SpeedSample>, maxCount: Int): List<SpeedSample> {
        if (samples.size <= maxCount || maxCount <= 2) return samples
        val step = (samples.size - 1).toDouble() / (maxCount - 1).toDouble()
        return (0 until maxCount).map { idx ->
            val i = (idx * step).roundToInt().coerceIn(0, samples.size - 1)
            samples[i]
        }
    }
}
