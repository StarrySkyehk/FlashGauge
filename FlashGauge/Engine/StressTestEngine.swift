import Darwin
import Foundation

struct StressProgress: Sendable {
    let writtenGB: Double
    let targetGB: Double
    let instantMBps: Double
    let rollingAvgMBps: Double
    let peakMBps: Double
    let samples: [SpeedSample]
    let thermalLevel: Int
    let statusMessage: String
}

enum StressTestEngine {
    static func run(
        rootURL: URL,
        metadata: VolumeMetadata,
        config: StressConfig,
        baselineSeqReadMBps: Double? = nil,
        baseline4KReadIOPS: Double? = nil,
        baseline4KWriteIOPS: Double? = nil,
        token: CancellationToken,
        onProgress: @escaping @Sendable (StressProgress) -> Void
    ) async throws -> StressTestResult {
        if metadata.isReadOnly {
            throw POSIXIOError.readOnlyVolume
        }

        return try await BenchmarkEngine.runOnIOQueue {
            try executeSync(
                rootURL: rootURL,
                metadata: metadata,
                config: config,
                baselineSeqReadMBps: baselineSeqReadMBps,
                baseline4KReadIOPS: baseline4KReadIOPS,
                baseline4KWriteIOPS: baseline4KWriteIOPS,
                token: token,
                onProgress: onProgress
            )
        }
    }

    private static func executeSync(
        rootURL: URL,
        metadata: VolumeMetadata,
        config: StressConfig,
        baselineSeqReadMBps: Double?,
        baseline4KReadIOPS: Double?,
        baseline4KWriteIOPS: Double?,
        token: CancellationToken,
        onProgress: @escaping @Sendable (StressProgress) -> Void
    ) throws -> StressTestResult {
        let (_, avail) = POSIXFileIO.capacityInfo(at: rootURL)
        let safetyReserve: Int64 = metadata.isInternal ? 1_500_000_000 : 256_000_000
        let safeAvail = max(0, avail - safetyReserve)

        let requestedBytes = Int64(config.targetSizeGB * 1_000_000_000.0)
        let segmentCapBytes: Int64 = Int64(min(config.segmentSizeMB, metadata.isFAT32Limited ? 1536 : 2048)) * 1_048_576
        let chunkBytes = max(1_048_576, config.blockSizeMB * 1_048_576)

        let effectiveTargetBytes: Int64
        if config.rollingWindowMode {
            let windowBytes = Int64(config.rollingWindowGB * 1_000_000_000.0)
            if safeAvail > 0 && windowBytes > safeAvail {
                throw POSIXIOError.insufficientSpace(requiredBytes: windowBytes + safetyReserve, availableBytes: avail)
            }
            effectiveTargetBytes = requestedBytes
        } else {
            if safeAvail > 0 && requestedBytes > safeAvail {
                if safeAvail < 2_000_000_000 {
                    throw POSIXIOError.insufficientSpace(requiredBytes: 2_000_000_000 + safetyReserve, availableBytes: avail)
                }
                effectiveTargetBytes = safeAvail
            } else {
                effectiveTargetBytes = requestedBytes
            }
        }

        let workDir = try POSIXFileIO.workingDirectory(for: rootURL)
        defer {
            POSIXFileIO.cleanupTempArtifacts(under: rootURL)
        }

        // Optional quick baseline 4K/SeqRead probe if none passed so NAND inference has full evidence
        var measuredSeqRead = baselineSeqReadMBps
        var measured4KRead = baseline4KReadIOPS
        var measured4KWrite = baseline4KWriteIOPS

        if measured4KRead == nil || measured4KWrite == nil {
            onProgress(StressProgress(
                writtenGB: 0,
                targetGB: Double(effectiveTargetBytes) / 1_000_000_000.0,
                instantMBps: 0,
                rollingAvgMBps: 0,
                peakMBps: 0,
                samples: [],
                thermalLevel: BenchmarkEngine.currentThermalLevel(),
                statusMessage: "预检随机 4K 特征用于颗粒推断..."
            ))
            let probePath = workDir.appendingPathComponent("fg_nand_probe.tmp").path
            defer { try? FileManager.default.removeItem(atPath: probePath) }
            let probeBytes: Int64 = min(128 * 1_048_576, max(32 * 1_048_576, safeAvail / 8))
            try POSIXFileIO.preallocateOrWriteFile(
                path: probePath,
                byteCount: probeBytes,
                chunkSize: 1_048_576,
                noCache: true,
                syncOnFinish: .fsyncEnd
            )
            if measuredSeqRead == nil {
                measuredSeqRead = try BenchmarkEngine.runSequentialRead(
                    segmentPaths: [probePath],
                    blockSizeBytes: 1_048_576,
                    noCache: true,
                    token: token,
                    startNs: POSIXFileIO.monotonicNanoseconds(),
                    onSample: { _ in }
                )
            }
            let r4kR = try BenchmarkEngine.runRandom4K(
                path: probePath,
                fileBytes: probeBytes,
                blockSize: 4096,
                isWrite: false,
                queueDepth: 4,
                durationSeconds: 2.0,
                noCache: true,
                syncPolicy: .none,
                token: token,
                onTick: { _, _ in }
            )
            let r4kW = try BenchmarkEngine.runRandom4K(
                path: probePath,
                fileBytes: probeBytes,
                blockSize: 4096,
                isWrite: true,
                queueDepth: 4,
                durationSeconds: 2.0,
                noCache: true,
                syncPolicy: .fsyncEnd,
                token: token,
                onTick: { _, _ in }
            )
            measured4KRead = r4kR.iops
            measured4KWrite = r4kW.iops
        }

        let buffer = AlignedBuffer(byteCount: chunkBytes)
        buffer.fillHighEntropy(seed: POSIXFileIO.monotonicNanoseconds() ^ 0x55AA_33CC)

        let t0 = POSIXFileIO.monotonicNanoseconds()
        var lastSampleNs = t0
        var bytesSinceLastSample: Int64 = 0
        var totalWritten: Int64 = 0
        var activeSegments: [(path: String, bytes: Int64)] = []
        var activeBytes: Int64 = 0
        let windowCapBytes = Int64(config.rollingWindowGB * 1_000_000_000.0)

        var samples: [SpeedSample] = []
        var peakMBps = 0.0
        var minMBps = Double.greatestFiniteMagnitude
        var peakThermal = BenchmarkEngine.currentThermalLevel()
        var stoppedForThermal = false
        var segIndex = 0
        var saltCounter: UInt64 = 1

        let sampleByteInterval: Int64 = max(16 * 1_048_576, min(128 * 1_048_576, effectiveTargetBytes / 180))

        while totalWritten < effectiveTargetBytes {
            if token.isCancelled || Task.isCancelled {
                throw POSIXIOError.cancelled
            }

            let thermal = BenchmarkEngine.currentThermalLevel()
            if thermal > peakThermal { peakThermal = thermal }
            if config.pauseOnCriticalThermal && thermal >= 3 && samples.count >= 8 {
                stoppedForThermal = true
                break
            }

            let segTarget = min(segmentCapBytes, effectiveTargetBytes - totalWritten)
            let segPath = workDir.appendingPathComponent("fg_stress_\(segIndex).tmp").path
            segIndex += 1

            let fd = try POSIXFileIO.openFile(
                path: segPath,
                flags: O_CREAT | O_WRONLY | O_TRUNC,
                noCache: true,
                disableReadAhead: true
            )

            var segWritten: Int64 = 0
            do {
                while segWritten < segTarget {
                    if token.isCancelled || Task.isCancelled {
                        POSIXFileIO.closeFile(fd)
                        throw POSIXIOError.cancelled
                    }
                    let currentThermal = BenchmarkEngine.currentThermalLevel()
                    if currentThermal > peakThermal { peakThermal = currentThermal }
                    if config.pauseOnCriticalThermal && currentThermal >= 3 && samples.count >= 8 {
                        stoppedForThermal = true
                        break
                    }

                    let toWrite = Int(min(Int64(chunkBytes), segTarget - segWritten))
                    buffer.stampPageSalts(baseCounter: saltCounter)
                    let opStart = POSIXFileIO.monotonicNanoseconds()
                    try POSIXFileIO.writeAll(fd: fd, buffer: buffer.rawPointer, count: toWrite)
                    if config.syncPolicy == .fsyncPerChunk {
                        try POSIXFileIO.syncFile(fd: fd, policy: .fsyncPerChunk)
                    }
                    let opEnd = POSIXFileIO.monotonicNanoseconds()

                    saltCounter &+= 1
                    segWritten += Int64(toWrite)
                    totalWritten += Int64(toWrite)
                    bytesSinceLastSample += Int64(toWrite)

                    let dtSample = Double(opEnd - lastSampleNs) / 1_000_000_000.0
                    if bytesSinceLastSample >= sampleByteInterval || dtSample >= 0.35 {
                        let safeDt = max(0.001, dtSample)
                        let inst = (Double(bytesSinceLastSample) / 1_048_576.0) / safeDt
                        let totalDt = max(0.001, Double(opEnd - t0) / 1_000_000_000.0)
                        let avg = (Double(totalWritten) / 1_048_576.0) / totalDt
                        let writtenGB = Double(totalWritten) / 1_000_000_000.0
                        let latMs = Double(opEnd - opStart) / 1_000_000.0

                        if inst > peakMBps { peakMBps = inst }
                        if inst < minMBps { minMBps = inst }

                        let sample = SpeedSample(
                            elapsedSeconds: totalDt,
                            writtenGB: writtenGB,
                            instantMBps: inst,
                            rollingAvgMBps: avg,
                            thermalLevel: currentThermal,
                            latencyMs: latMs
                        )
                        samples.append(sample)

                        onProgress(StressProgress(
                            writtenGB: writtenGB,
                            targetGB: Double(effectiveTargetBytes) / 1_000_000_000.0,
                            instantMBps: inst,
                            rollingAvgMBps: avg,
                            peakMBps: peakMBps,
                            samples: BenchmarkEngine.downsampleSamples(samples, maxCount: 300),
                            thermalLevel: currentThermal,
                            statusMessage: config.rollingWindowMode ? "滚动窗口持续写入（热耐力）..." : "持续全分配写入（探测 SLC 拐点）..."
                        ))

                        lastSampleNs = opEnd
                        bytesSinceLastSample = 0
                    }
                }

                if config.syncPolicy == .fsyncEnd || config.syncPolicy == .fullFsyncEnd {
                    try POSIXFileIO.syncFile(fd: fd, policy: config.syncPolicy)
                }
                POSIXFileIO.closeFile(fd)
            } catch {
                POSIXFileIO.closeFile(fd)
                throw error
            }

            activeSegments.append((segPath, segWritten))
            activeBytes += segWritten

            if config.rollingWindowMode {
                while activeBytes > windowCapBytes && activeSegments.count > 1 {
                    let oldest = activeSegments.removeFirst()
                    try? FileManager.default.removeItem(atPath: oldest.path)
                    activeBytes -= oldest.bytes
                }
            }

            if stoppedForThermal { break }
        }

        let duration = max(0.001, Double(POSIXFileIO.monotonicNanoseconds() - t0) / 1_000_000_000.0)
        let totalWrittenGB = Double(totalWritten) / 1_000_000_000.0
        let avgMBps = (Double(totalWritten) / 1_048_576.0) / duration
        let storedSamples = BenchmarkEngine.downsampleSamples(samples, maxCount: 1000)

        let slcAnalysis = SLCCacheAnalyzer.analyze(samples: storedSamples)
        let nandReport = NANDTypeInferencer.infer(
            slcAnalysis: slcAnalysis,
            totalWrittenGB: totalWrittenGB,
            seqReadMBps: measuredSeqRead,
            random4KWriteIOPS: measured4KWrite,
            random4KReadIOPS: measured4KRead,
            freeCapacityGB: metadata.availableGB,
            isExternal: !metadata.isInternal,
            fileSystemType: metadata.fileSystemType
        )

        return StressTestResult(
            config: config,
            samples: storedSamples,
            totalWrittenGB: totalWrittenGB,
            durationSeconds: duration,
            peakMBps: peakMBps,
            averageMBps: avgMBps,
            minMBps: minMBps == Double.greatestFiniteMagnitude ? 0 : minMBps,
            peakThermalLevel: peakThermal,
            stoppedForThermal: stoppedForThermal,
            slcAnalysis: slcAnalysis,
            nandReport: nandReport
        )
    }
}
