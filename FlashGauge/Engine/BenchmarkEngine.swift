import Darwin
import Foundation

final class CancellationToken: @unchecked Sendable {
    private let lock = NSLock()
    private var cancelled = false

    func cancel() {
        lock.lock()
        cancelled = true
        lock.unlock()
    }

    var isCancelled: Bool {
        lock.lock()
        let v = cancelled
        lock.unlock()
        return v
    }
}

struct BenchmarkProgress: Sendable {
    let phaseName: String
    let currentRound: Int
    let totalRounds: Int
    let fractionCompleted: Double
    let liveMBps: Double
    let liveIOPS: Double
    let recentSamples: [SpeedSample]
    let thermalLevel: Int
}

enum BenchmarkEngine {
    static func run(
        rootURL: URL,
        metadata: VolumeMetadata,
        config rawConfig: BenchmarkConfig,
        token: CancellationToken,
        onProgress: @escaping @Sendable (BenchmarkProgress) -> Void
    ) async throws -> BenchmarkRunResult {
        let config = rawConfig.clampedForStorage
        if metadata.isReadOnly && config.direction != .readOnly {
            throw POSIXIOError.readOnlyVolume
        }

        return try await runOnIOQueue {
            try executeSync(
                rootURL: rootURL,
                metadata: metadata,
                config: config,
                token: token,
                onProgress: onProgress
            )
        }
    }

    static func runOnIOQueue<T: Sendable>(_ block: @escaping @Sendable () throws -> T) async throws -> T {
        try await withCheckedThrowingContinuation { continuation in
            DispatchQueue.global(qos: .userInitiated).async {
                do {
                    let result = try block()
                    continuation.resume(returning: result)
                } catch {
                    continuation.resume(throwing: error)
                }
            }
        }
    }

    private static func executeSync(
        rootURL: URL,
        metadata: VolumeMetadata,
        config: BenchmarkConfig,
        token: CancellationToken,
        onProgress: @escaping @Sendable (BenchmarkProgress) -> Void
    ) throws -> BenchmarkRunResult {
        let startNs = POSIXFileIO.monotonicNanoseconds()
        let initialThermal = currentThermalLevel()
        var peakThermal = initialThermal

        let neededSeqBytes = Int64(config.sequentialFileSizeMB) * 1_048_576
        let neededRandBytes = Int64(config.randomFileSizeMB) * 1_048_576
        let maxNeeded = max(
            config.workload == .random4KOnly ? 0 : neededSeqBytes,
            config.workload == .sequentialOnly ? 0 : neededRandBytes
        )

        if !metadata.isReadOnly {
            let safetyReserve: Int64 = metadata.isInternal ? 1_000_000_000 : 128_000_000
            let (_, avail) = POSIXFileIO.capacityInfo(at: rootURL)
            if avail > 0 && maxNeeded + safetyReserve > avail {
                throw POSIXIOError.insufficientSpace(requiredBytes: maxNeeded + safetyReserve, availableBytes: avail)
            }
        }

        let workDir: URL?
        if metadata.isReadOnly {
            workDir = nil
        } else {
            workDir = try POSIXFileIO.workingDirectory(for: rootURL)
        }
        defer {
            if !metadata.isReadOnly {
                POSIXFileIO.cleanupTempArtifacts(under: rootURL)
            }
        }

        var timelineSamples: [SpeedSample] = []
        var seqWriteSamples: [Double] = []
        var seqReadSamples: [Double] = []
        var mixedSamples: [Double] = []

        var r4kWriteQ1IOPS: [Double] = []
        var r4kWriteQ1MBps: [Double] = []
        var r4kWriteQ1Lat: [Double] = []

        var r4kReadQ1IOPS: [Double] = []
        var r4kReadQ1MBps: [Double] = []
        var r4kReadQ1Lat: [Double] = []

        var r4kWriteHighIOPS: [Double] = []
        var r4kWriteHighMBps: [Double] = []
        var r4kWriteHighLat: [Double] = []

        var r4kReadHighIOPS: [Double] = []
        var r4kReadHighMBps: [Double] = []
        var r4kReadHighLat: [Double] = []

        let highQD = max(2, config.randomQueueDepth)
        let includeHighQD = config.runHighQDComparison && config.randomQueueDepth > 1

        let totalRounds = config.repeatCount
        let includeSeq = (config.workload == .fullSuite || config.workload == .sequentialOnly)
        let includeRand = (config.workload == .fullSuite || config.workload == .random4KOnly)
        let includeMixed = (config.workload == .mixedIO)

        // Count active substeps for smooth progress reporting
        var stepsPerRound = 0
        if includeSeq {
            if config.direction == .writeAndRead { stepsPerRound += 2 }
            else { stepsPerRound += 1 }
        }
        if includeMixed { stepsPerRound += 1 }
        if includeRand {
            let dirCount = (config.direction == .writeAndRead) ? 2 : 1
            stepsPerRound += dirCount * (includeHighQD ? 2 : 1)
        }
        stepsPerRound = max(stepsPerRound, 1)

        let totalSteps = (config.warmupPass ? 1 : 0) * stepsPerRound + totalRounds * stepsPerRound
        var completedSteps = 0

        func checkCancel() throws {
            if token.isCancelled || Task.isCancelled {
                throw POSIXIOError.cancelled
            }
        }

        func emitProgress(phase: String, round: Int, stepFraction: Double, liveMBps: Double, liveIOPS: Double) {
            let t = currentThermalLevel()
            if t > peakThermal { peakThermal = t }
            let overall = min(1.0, (Double(completedSteps) + stepFraction) / Double(max(totalSteps, 1)))
            onProgress(BenchmarkProgress(
                phaseName: phase,
                currentRound: max(1, round),
                totalRounds: totalRounds,
                fractionCompleted: overall,
                liveMBps: liveMBps,
                liveIOPS: liveIOPS,
                recentSamples: Array(timelineSamples.suffix(120)),
                thermalLevel: t
            ))
        }

        // Optional warmup pass (not recorded in statistics)
        if config.warmupPass && !metadata.isReadOnly, let dir = workDir {
            try checkCancel()
            emitProgress(phase: "预热轮次（不计入统计）", round: 0, stepFraction: 0.2, liveMBps: 0, liveIOPS: 0)
            let warmPath = dir.appendingPathComponent("fg_warmup.tmp").path
            _ = try runSequentialWrite(
                pathPrefix: warmPath,
                totalBytes: min(neededSeqBytes, 128 * 1_048_576),
                blockSizeBytes: config.sequentialBlockSizeKB * 1024,
                noCache: config.bypassPageCache,
                syncPolicy: config.syncPolicy,
                isFAT32: metadata.isFAT32Limited,
                token: token,
                startNs: startNs,
                onSample: { _ in }
            )
            try? FileManager.default.removeItem(atPath: warmPath)
            completedSteps += stepsPerRound
        }

        // Handle read-only external disk seed lookup
        var readOnlyExistingFile: URL?
        if metadata.isReadOnly {
            readOnlyExistingFile = findLargestReadableFile(under: rootURL, minSizeBytes: 4 * 1_048_576)
            if readOnlyExistingFile == nil {
                throw POSIXIOError.readOnlyVolume
            }
        }

        for round in 1...totalRounds {
            try checkCancel()

            // 1. Sequential
            if includeSeq {
                if let dir = workDir {
                    let seqBase = dir.appendingPathComponent("fg_seq_r\(round)").path
                    var createdSegments: [String] = []
                    defer {
                        for seg in createdSegments {
                            try? FileManager.default.removeItem(atPath: seg)
                        }
                    }

                    if config.direction == .writeAndRead || config.direction == .writeOnly {
                        try checkCancel()
                        let res = try runSequentialWrite(
                            pathPrefix: seqBase,
                            totalBytes: neededSeqBytes,
                            blockSizeBytes: config.sequentialBlockSizeKB * 1024,
                            noCache: config.bypassPageCache,
                            syncPolicy: config.syncPolicy,
                            isFAT32: metadata.isFAT32Limited,
                            token: token,
                            startNs: startNs,
                            onSample: { sample in
                                timelineSamples.append(sample)
                                emitProgress(
                                    phase: "顺序写入 (第 \(round)/\(totalRounds) 轮)",
                                    round: round,
                                    stepFraction: 0.5,
                                    liveMBps: sample.instantMBps,
                                    liveIOPS: 0
                                )
                            }
                        )
                        createdSegments = res.segmentPaths
                        seqWriteSamples.append(res.mbps)
                        completedSteps += 1
                    } else if config.direction == .readOnly {
                        // Prepare unmeasured seed file for pure read benchmark
                        emitProgress(
                            phase: "准备只读测试文件...",
                            round: round,
                            stepFraction: 0.1,
                            liveMBps: 0,
                            liveIOPS: 0
                        )
                        let prep = try runSequentialWrite(
                            pathPrefix: seqBase,
                            totalBytes: neededSeqBytes,
                            blockSizeBytes: max(1024 * 1024, config.sequentialBlockSizeKB * 1024),
                            noCache: true,
                            syncPolicy: .fsyncEnd,
                            isFAT32: metadata.isFAT32Limited,
                            token: token,
                            startNs: startNs,
                            onSample: { _ in }
                        )
                        createdSegments = prep.segmentPaths
                    }

                    if config.direction == .writeAndRead || config.direction == .readOnly {
                        try checkCancel()
                        let readMBps = try runSequentialRead(
                            segmentPaths: createdSegments,
                            blockSizeBytes: config.sequentialBlockSizeKB * 1024,
                            noCache: config.bypassPageCache,
                            token: token,
                            startNs: startNs,
                            onSample: { sample in
                                timelineSamples.append(sample)
                                emitProgress(
                                    phase: "顺序读取 (第 \(round)/\(totalRounds) 轮)",
                                    round: round,
                                    stepFraction: 0.5,
                                    liveMBps: sample.instantMBps,
                                    liveIOPS: 0
                                )
                            }
                        )
                        seqReadSamples.append(readMBps)
                        completedSteps += 1
                    }
                } else if let roFile = readOnlyExistingFile {
                    try checkCancel()
                    let readMBps = try runSequentialRead(
                        segmentPaths: [roFile.path],
                        blockSizeBytes: config.sequentialBlockSizeKB * 1024,
                        noCache: config.bypassPageCache,
                        token: token,
                        startNs: startNs,
                        onSample: { sample in
                            timelineSamples.append(sample)
                            emitProgress(
                                phase: "只读卷顺序读取 (第 \(round)/\(totalRounds) 轮)",
                                round: round,
                                stepFraction: 0.5,
                                liveMBps: sample.instantMBps,
                                liveIOPS: 0
                            )
                        }
                    )
                    seqReadSamples.append(readMBps)
                    completedSteps += 1
                }
            }

            // 2. Mixed 70/30 R/W
            if includeMixed, let dir = workDir {
                try checkCancel()
                let mixPath = dir.appendingPathComponent("fg_mix_r\(round).tmp").path
                defer { try? FileManager.default.removeItem(atPath: mixPath) }

                let mixMBps = try runMixedWorkload(
                    path: mixPath,
                    totalBytes: min(neededSeqBytes, 512 * 1_048_576),
                    blockSizeBytes: max(64 * 1024, config.sequentialBlockSizeKB * 1024),
                    readRatio: config.mixedReadRatio,
                    noCache: config.bypassPageCache,
                    syncPolicy: config.syncPolicy,
                    token: token,
                    startNs: startNs,
                    onSample: { sample in
                        timelineSamples.append(sample)
                        emitProgress(
                            phase: "混合读写 70/30 (第 \(round)/\(totalRounds) 轮)",
                            round: round,
                            stepFraction: 0.5,
                            liveMBps: sample.instantMBps,
                            liveIOPS: 0
                        )
                    }
                )
                mixedSamples.append(mixMBps)
                completedSteps += 1
            }

            // 3. Random 4K
            if includeRand {
                if let dir = workDir {
                    let randPath = dir.appendingPathComponent("fg_rand4k_r\(round).tmp").path
                    defer { try? FileManager.default.removeItem(atPath: randPath) }

                    emitProgress(
                        phase: "准备 4K 随机测试区...",
                        round: round,
                        stepFraction: 0.1,
                        liveMBps: 0,
                        liveIOPS: 0
                    )
                    try POSIXFileIO.preallocateOrWriteFile(
                        path: randPath,
                        byteCount: neededRandBytes,
                        chunkSize: 2 * 1_048_576,
                        noCache: true,
                        syncOnFinish: .fsyncEnd,
                        seed: UInt64(round) &* 0x517C_C1B7_2722_0A95
                    )

                    if config.direction == .writeAndRead || config.direction == .writeOnly {
                        try checkCancel()
                        let q1 = try runRandom4K(
                            path: randPath,
                            fileBytes: neededRandBytes,
                            blockSize: config.randomBlockSizeBytes,
                            isWrite: true,
                            queueDepth: 1,
                            durationSeconds: config.randomDurationSeconds,
                            noCache: config.bypassPageCache,
                            syncPolicy: config.syncPolicy,
                            token: token,
                            onTick: { iops, mbps in
                                emitProgress(
                                    phase: "随机 4K 写入 Q1 (第 \(round)/\(totalRounds) 轮)",
                                    round: round,
                                    stepFraction: 0.5,
                                    liveMBps: mbps,
                                    liveIOPS: iops
                                )
                            }
                        )
                        r4kWriteQ1IOPS.append(q1.iops)
                        r4kWriteQ1MBps.append(q1.mbps)
                        r4kWriteQ1Lat.append(contentsOf: q1.latenciesUs)
                        completedSteps += 1

                        if includeHighQD {
                            try checkCancel()
                            let qH = try runRandom4K(
                                path: randPath,
                                fileBytes: neededRandBytes,
                                blockSize: config.randomBlockSizeBytes,
                                isWrite: true,
                                queueDepth: highQD,
                                durationSeconds: config.randomDurationSeconds,
                                noCache: config.bypassPageCache,
                                syncPolicy: config.syncPolicy,
                                token: token,
                                onTick: { iops, mbps in
                                    emitProgress(
                                        phase: "随机 4K 写入 Q\(highQD) (第 \(round)/\(totalRounds) 轮)",
                                        round: round,
                                        stepFraction: 0.5,
                                        liveMBps: mbps,
                                        liveIOPS: iops
                                    )
                                }
                            )
                            r4kWriteHighIOPS.append(qH.iops)
                            r4kWriteHighMBps.append(qH.mbps)
                            r4kWriteHighLat.append(contentsOf: qH.latenciesUs)
                            completedSteps += 1
                        }
                    }

                    if config.direction == .writeAndRead || config.direction == .readOnly {
                        try checkCancel()
                        let q1 = try runRandom4K(
                            path: randPath,
                            fileBytes: neededRandBytes,
                            blockSize: config.randomBlockSizeBytes,
                            isWrite: false,
                            queueDepth: 1,
                            durationSeconds: config.randomDurationSeconds,
                            noCache: config.bypassPageCache,
                            syncPolicy: config.syncPolicy,
                            token: token,
                            onTick: { iops, mbps in
                                emitProgress(
                                    phase: "随机 4K 读取 Q1 (第 \(round)/\(totalRounds) 轮)",
                                    round: round,
                                    stepFraction: 0.5,
                                    liveMBps: mbps,
                                    liveIOPS: iops
                                )
                            }
                        )
                        r4kReadQ1IOPS.append(q1.iops)
                        r4kReadQ1MBps.append(q1.mbps)
                        r4kReadQ1Lat.append(contentsOf: q1.latenciesUs)
                        completedSteps += 1

                        if includeHighQD {
                            try checkCancel()
                            let qH = try runRandom4K(
                                path: randPath,
                                fileBytes: neededRandBytes,
                                blockSize: config.randomBlockSizeBytes,
                                isWrite: false,
                                queueDepth: highQD,
                                durationSeconds: config.randomDurationSeconds,
                                noCache: config.bypassPageCache,
                                syncPolicy: config.syncPolicy,
                                token: token,
                                onTick: { iops, mbps in
                                    emitProgress(
                                        phase: "随机 4K 读取 Q\(highQD) (第 \(round)/\(totalRounds) 轮)",
                                        round: round,
                                        stepFraction: 0.5,
                                        liveMBps: mbps,
                                        liveIOPS: iops
                                    )
                                }
                            )
                            r4kReadHighIOPS.append(qH.iops)
                            r4kReadHighMBps.append(qH.mbps)
                            r4kReadHighLat.append(contentsOf: qH.latenciesUs)
                            completedSteps += 1
                        }
                    }
                } else if let roFile = readOnlyExistingFile {
                    let roSize = (try? roFile.resourceValues(forKeys: [.fileSizeKey]).fileSize).map { Int64($0) } ?? 0
                    if roSize >= 4 * 1_048_576 {
                        try checkCancel()
                        let q1 = try runRandom4K(
                            path: roFile.path,
                            fileBytes: roSize,
                            blockSize: config.randomBlockSizeBytes,
                            isWrite: false,
                            queueDepth: 1,
                            durationSeconds: config.randomDurationSeconds,
                            noCache: config.bypassPageCache,
                            syncPolicy: .none,
                            token: token,
                            onTick: { iops, mbps in
                                emitProgress(
                                    phase: "只读卷随机 4K 读取 Q1 (第 \(round)/\(totalRounds) 轮)",
                                    round: round,
                                    stepFraction: 0.5,
                                    liveMBps: mbps,
                                    liveIOPS: iops
                                )
                            }
                        )
                        r4kReadQ1IOPS.append(q1.iops)
                        r4kReadQ1MBps.append(q1.mbps)
                        r4kReadQ1Lat.append(contentsOf: q1.latenciesUs)
                        completedSteps += 1
                    }
                }
            }

            if round < totalRounds && config.cooldownSeconds > 0 {
                try sleepInterruptibly(seconds: config.cooldownSeconds, token: token)
            }
        }

        let seqWStat = seqWriteSamples.isEmpty ? nil : StatisticsCalculator.summarize(seqWriteSamples)
        let seqRStat = seqReadSamples.isEmpty ? nil : StatisticsCalculator.summarize(seqReadSamples)
        let mixedStat = mixedSamples.isEmpty ? nil : StatisticsCalculator.summarize(mixedSamples)

        let r4kWQ1 = r4kWriteQ1IOPS.isEmpty ? nil : Random4KMetric(
            queueDepth: 1,
            iops: StatisticsCalculator.summarize(r4kWriteQ1IOPS),
            mbps: StatisticsCalculator.summarize(r4kWriteQ1MBps),
            latency: StatisticsCalculator.latencyStats(fromMicroseconds: r4kWriteQ1Lat)
        )
        let r4kRQ1 = r4kReadQ1IOPS.isEmpty ? nil : Random4KMetric(
            queueDepth: 1,
            iops: StatisticsCalculator.summarize(r4kReadQ1IOPS),
            mbps: StatisticsCalculator.summarize(r4kReadQ1MBps),
            latency: StatisticsCalculator.latencyStats(fromMicroseconds: r4kReadQ1Lat)
        )
        let r4kWH = r4kWriteHighIOPS.isEmpty ? nil : Random4KMetric(
            queueDepth: highQD,
            iops: StatisticsCalculator.summarize(r4kWriteHighIOPS),
            mbps: StatisticsCalculator.summarize(r4kWriteHighMBps),
            latency: StatisticsCalculator.latencyStats(fromMicroseconds: r4kWriteHighLat)
        )
        let r4kRH = r4kReadHighIOPS.isEmpty ? nil : Random4KMetric(
            queueDepth: highQD,
            iops: StatisticsCalculator.summarize(r4kReadHighIOPS),
            mbps: StatisticsCalculator.summarize(r4kReadHighMBps),
            latency: StatisticsCalculator.latencyStats(fromMicroseconds: r4kReadHighLat)
        )

        let diagnosis = StatisticsCalculator.diagnoseVariance(
            primarySummary: seqWStat ?? r4kWQ1?.iops ?? mixedStat,
            secondarySummary: seqRStat ?? r4kRQ1?.iops,
            initialThermal: initialThermal,
            peakThermal: peakThermal
        )

        let totalDuration = Double(POSIXFileIO.monotonicNanoseconds() - startNs) / 1_000_000_000.0
        emitProgress(phase: "测速完成", round: totalRounds, stepFraction: 1.0, liveMBps: 0, liveIOPS: 0)

        return BenchmarkRunResult(
            config: config,
            seqWrite: seqWStat,
            seqRead: seqRStat,
            mixed: mixedStat,
            random4KWriteQ1: r4kWQ1,
            random4KReadQ1: r4kRQ1,
            random4KWriteHighQD: r4kWH,
            random4KReadHighQD: r4kRH,
            timelineSamples: downsampleSamples(timelineSamples, maxCount: 400),
            initialThermalLevel: initialThermal,
            peakThermalLevel: peakThermal,
            stabilityDiagnosis: diagnosis,
            totalDurationSeconds: totalDuration
        )
    }

    // MARK: - Reusable Primitives

    struct SeqWriteOutput {
        let mbps: Double
        let segmentPaths: [String]
    }

    static func runSequentialWrite(
        pathPrefix: String,
        totalBytes: Int64,
        blockSizeBytes: Int,
        noCache: Bool,
        syncPolicy: SyncPolicy,
        isFAT32: Bool,
        token: CancellationToken,
        startNs: UInt64,
        onSample: (SpeedSample) -> Void
    ) throws -> SeqWriteOutput {
        let maxSegBytes: Int64 = isFAT32 ? 1_536 * 1_048_576 : 2_048 * 1_048_576
        let safeBlock = max(4096, blockSizeBytes)
        let buffer = AlignedBuffer(byteCount: safeBlock)
        buffer.fillHighEntropy(seed: POSIXFileIO.monotonicNanoseconds() ^ 0xA5A5_5A5A)

        var segmentPaths: [String] = []
        var remaining = totalBytes
        var segIdx = 0
        var saltCounter: UInt64 = 1

        let t0 = POSIXFileIO.monotonicNanoseconds()
        var lastSampleNs = t0
        var bytesSinceLastSample: Int64 = 0
        var totalWritten: Int64 = 0

        while remaining > 0 {
            if token.isCancelled || Task.isCancelled { throw POSIXIOError.cancelled }
            let segSize = min(remaining, maxSegBytes)
            let segPath = "\(pathPrefix)_s\(segIdx).tmp"
            segmentPaths.append(segPath)

            let fd = try POSIXFileIO.openFile(
                path: segPath,
                flags: O_CREAT | O_WRONLY | O_TRUNC,
                noCache: noCache,
                disableReadAhead: true
            )
            defer { POSIXFileIO.closeFile(fd) }

            var segRem = segSize
            while segRem > 0 {
                if token.isCancelled || Task.isCancelled { throw POSIXIOError.cancelled }
                let chunk = Int(min(Int64(safeBlock), segRem))
                buffer.stampPageSalts(baseCounter: saltCounter)
                try POSIXFileIO.writeAll(fd: fd, buffer: buffer.rawPointer, count: chunk)
                if syncPolicy == .fsyncPerChunk {
                    try POSIXFileIO.syncFile(fd: fd, policy: .fsyncPerChunk)
                }
                saltCounter &+= 1
                segRem -= Int64(chunk)
                totalWritten += Int64(chunk)
                bytesSinceLastSample += Int64(chunk)

                let now = POSIXFileIO.monotonicNanoseconds()
                let dtSample = Double(now - lastSampleNs) / 1_000_000_000.0
                if dtSample >= 0.25 {
                    let dtTotal = max(0.001, Double(now - t0) / 1_000_000_000.0)
                    let inst = (Double(bytesSinceLastSample) / 1_048_576.0) / dtSample
                    let avg = (Double(totalWritten) / 1_048_576.0) / dtTotal
                    onSample(SpeedSample(
                        elapsedSeconds: Double(now - startNs) / 1_000_000_000.0,
                        writtenGB: Double(totalWritten) / 1_000_000_000.0,
                        instantMBps: inst,
                        rollingAvgMBps: avg,
                        thermalLevel: currentThermalLevel()
                    ))
                    lastSampleNs = now
                    bytesSinceLastSample = 0
                }
            }

            if syncPolicy == .fsyncEnd || syncPolicy == .fullFsyncEnd {
                try POSIXFileIO.syncFile(fd: fd, policy: syncPolicy)
            }
            remaining -= segSize
            segIdx += 1
        }

        let elapsed = max(0.0001, Double(POSIXFileIO.monotonicNanoseconds() - t0) / 1_000_000_000.0)
        let mbps = (Double(totalWritten) / 1_048_576.0) / elapsed
        return SeqWriteOutput(mbps: mbps, segmentPaths: segmentPaths)
    }

    static func runSequentialRead(
        segmentPaths: [String],
        blockSizeBytes: Int,
        noCache: Bool,
        token: CancellationToken,
        startNs: UInt64,
        onSample: (SpeedSample) -> Void
    ) throws -> Double {
        let safeBlock = max(4096, blockSizeBytes)
        let buffer = AlignedBuffer(byteCount: safeBlock)
        let t0 = POSIXFileIO.monotonicNanoseconds()
        var lastSampleNs = t0
        var bytesSinceLastSample: Int64 = 0
        var totalRead: Int64 = 0

        for segPath in segmentPaths {
            if token.isCancelled || Task.isCancelled { throw POSIXIOError.cancelled }
            let fd = try POSIXFileIO.openFile(
                path: segPath,
                flags: O_RDONLY,
                noCache: noCache,
                disableReadAhead: true
            )
            defer { POSIXFileIO.closeFile(fd) }

            while true {
                if token.isCancelled || Task.isCancelled { throw POSIXIOError.cancelled }
                let n = try POSIXFileIO.readAll(fd: fd, buffer: buffer.rawPointer, count: safeBlock)
                if n <= 0 { break }
                totalRead += Int64(n)
                bytesSinceLastSample += Int64(n)

                let now = POSIXFileIO.monotonicNanoseconds()
                let dtSample = Double(now - lastSampleNs) / 1_000_000_000.0
                if dtSample >= 0.25 {
                    let dtTotal = max(0.001, Double(now - t0) / 1_000_000_000.0)
                    let inst = (Double(bytesSinceLastSample) / 1_048_576.0) / dtSample
                    let avg = (Double(totalRead) / 1_048_576.0) / dtTotal
                    onSample(SpeedSample(
                        elapsedSeconds: Double(now - startNs) / 1_000_000_000.0,
                        writtenGB: Double(totalRead) / 1_000_000_000.0,
                        instantMBps: inst,
                        rollingAvgMBps: avg,
                        thermalLevel: currentThermalLevel()
                    ))
                    lastSampleNs = now
                    bytesSinceLastSample = 0
                }
            }
        }

        let elapsed = max(0.0001, Double(POSIXFileIO.monotonicNanoseconds() - t0) / 1_000_000_000.0)
        return (Double(totalRead) / 1_048_576.0) / elapsed
    }

    static func runMixedWorkload(
        path: String,
        totalBytes: Int64,
        blockSizeBytes: Int,
        readRatio: Double,
        noCache: Bool,
        syncPolicy: SyncPolicy,
        token: CancellationToken,
        startNs: UInt64,
        onSample: (SpeedSample) -> Void
    ) throws -> Double {
        try POSIXFileIO.preallocateOrWriteFile(
            path: path,
            byteCount: totalBytes,
            chunkSize: 1_048_576,
            noCache: true,
            syncOnFinish: .fsyncEnd
        )

        let safeBlock = max(4096, blockSizeBytes)
        let blockCount = max(1, Int(totalBytes / Int64(safeBlock)))
        let fd = try POSIXFileIO.openFile(path: path, flags: O_RDWR, noCache: noCache, disableReadAhead: true)
        defer { POSIXFileIO.closeFile(fd) }

        let buffer = AlignedBuffer(byteCount: safeBlock)
        buffer.fillHighEntropy(seed: 0x1122_3344_5566_7788)

        var prng = SplitMix64(seed: POSIXFileIO.monotonicNanoseconds() ^ 0x7777)
        let operations = max(64, blockCount)
        let t0 = POSIXFileIO.monotonicNanoseconds()
        var lastSampleNs = t0
        var bytesSinceLastSample: Int64 = 0
        var totalBytesMoved: Int64 = 0

        for idx in 0..<operations {
            if token.isCancelled || Task.isCancelled { throw POSIXIOError.cancelled }
            let slot = prng.nextInt(upperBound: blockCount)
            let offset = Int64(slot) * Int64(safeBlock)
            let isRead = Double(prng.next() % 1000) / 1000.0 < readRatio
            if isRead {
                _ = try POSIXFileIO.preadAll(fd: fd, buffer: buffer.rawPointer, count: safeBlock, offset: offset)
            } else {
                buffer.stampPageSalts(baseCounter: UInt64(idx))
                try POSIXFileIO.pwriteAll(fd: fd, buffer: buffer.rawPointer, count: safeBlock, offset: offset)
            }
            totalBytesMoved += Int64(safeBlock)
            bytesSinceLastSample += Int64(safeBlock)

            let now = POSIXFileIO.monotonicNanoseconds()
            let dtSample = Double(now - lastSampleNs) / 1_000_000_000.0
            if dtSample >= 0.25 {
                let dtTotal = max(0.001, Double(now - t0) / 1_000_000_000.0)
                let inst = (Double(bytesSinceLastSample) / 1_048_576.0) / dtSample
                let avg = (Double(totalBytesMoved) / 1_048_576.0) / dtTotal
                onSample(SpeedSample(
                    elapsedSeconds: Double(now - startNs) / 1_000_000_000.0,
                    writtenGB: Double(totalBytesMoved) / 1_000_000_000.0,
                    instantMBps: inst,
                    rollingAvgMBps: avg,
                    thermalLevel: currentThermalLevel()
                ))
                lastSampleNs = now
                bytesSinceLastSample = 0
            }
        }
        try POSIXFileIO.syncFile(fd: fd, policy: syncPolicy)
        let elapsed = max(0.0001, Double(POSIXFileIO.monotonicNanoseconds() - t0) / 1_000_000_000.0)
        return (Double(totalBytesMoved) / 1_048_576.0) / elapsed
    }

    struct Random4KRawOutput {
        let iops: Double
        let mbps: Double
        let latenciesUs: [Double]
    }

    static func runRandom4K(
        path: String,
        fileBytes: Int64,
        blockSize: Int,
        isWrite: Bool,
        queueDepth: Int,
        durationSeconds: Double,
        noCache: Bool,
        syncPolicy: SyncPolicy,
        token: CancellationToken,
        onTick: (Double, Double) -> Void
    ) throws -> Random4KRawOutput {
        let safeBlock = max(4096, blockSize)
        let slotCount = max(1, Int(fileBytes / Int64(safeBlock)))
        let workers = max(1, min(queueDepth, 32))
        let flags: Int32 = isWrite ? O_RDWR : O_RDONLY

        let deadlineNs = POSIXFileIO.monotonicNanoseconds() + UInt64(durationSeconds * 1_000_000_000.0)
        let startNs = POSIXFileIO.monotonicNanoseconds()

        let statsLock = NSLock()
        var totalOps: Int64 = 0
        var totalLatenciesUs: [Double] = []
        totalLatenciesUs.reserveCapacity(4096)
        var capturedError: Error?

        let group = DispatchGroup()
        let queue = DispatchQueue(label: "com.flashgauge.rand4k", attributes: .concurrent)

        for workerIdx in 0..<workers {
            group.enter()
            queue.async {
                defer { group.leave() }
                do {
                    let fd = try POSIXFileIO.openFile(path: path, flags: flags, noCache: noCache, disableReadAhead: true)
                    defer { POSIXFileIO.closeFile(fd) }

                    let buffer = AlignedBuffer(byteCount: safeBlock)
                    if isWrite {
                        buffer.fillHighEntropy(seed: UInt64(workerIdx + 1) &* 0x9E37_79B9)
                    }

                    var prng = SplitMix64(seed: (POSIXFileIO.monotonicNanoseconds() ^ UInt64(workerIdx &* 1315423911)) | 1)
                    var localOps: Int64 = 0
                    var localLats: [Double] = []
                    localLats.reserveCapacity(512)
                    var sampleStride = 0

                    while POSIXFileIO.monotonicNanoseconds() < deadlineNs {
                        if token.isCancelled {
                            throw POSIXIOError.cancelled
                        }
                        let slot = prng.nextInt(upperBound: slotCount)
                        let offset = Int64(slot) * Int64(safeBlock)
                        let opStart = POSIXFileIO.monotonicNanoseconds()
                        if isWrite {
                            buffer.stampPageSalts(baseCounter: UInt64(localOps) &+ UInt64(workerIdx) << 32)
                            try POSIXFileIO.pwriteAll(fd: fd, buffer: buffer.rawPointer, count: safeBlock, offset: offset)
                            if syncPolicy == .fsyncPerChunk {
                                try POSIXFileIO.syncFile(fd: fd, policy: .fsyncPerChunk)
                            }
                        } else {
                            _ = try POSIXFileIO.preadAll(fd: fd, buffer: buffer.rawPointer, count: safeBlock, offset: offset)
                        }
                        let opEnd = POSIXFileIO.monotonicNanoseconds()
                        localOps += 1
                        sampleStride += 1
                        if sampleStride >= 4 || localLats.count < 256 {
                            sampleStride = 0
                            if localLats.count < 2500 {
                                localLats.append(Double(opEnd - opStart) / 1000.0)
                            }
                        }
                    }

                    if isWrite && (syncPolicy == .fsyncEnd || syncPolicy == .fullFsyncEnd) {
                        try POSIXFileIO.syncFile(fd: fd, policy: syncPolicy)
                    }

                    statsLock.lock()
                    totalOps += localOps
                    totalLatenciesUs.append(contentsOf: localLats)
                    statsLock.unlock()
                } catch {
                    statsLock.lock()
                    if capturedError == nil { capturedError = error }
                    statsLock.unlock()
                }
            }
        }

        // Poll progress softly while workers run
        while group.wait(timeout: .now() + 0.25) == .timedOut {
            if token.isCancelled || Task.isCancelled {
                break
            }
            let elapsed = max(0.1, Double(POSIXFileIO.monotonicNanoseconds() - startNs) / 1_000_000_000.0)
            let estRate = elapsed / max(durationSeconds, 0.1)
            onTick(Double(max(totalOps, 1)) / elapsed, Double(safeBlock) / 1_048_576.0 * (Double(max(totalOps, 1)) / elapsed) * max(0.2, estRate))
        }
        group.wait()

        if let err = capturedError {
            throw err
        }
        if token.isCancelled || Task.isCancelled {
            throw POSIXIOError.cancelled
        }

        let elapsed = max(0.001, Double(POSIXFileIO.monotonicNanoseconds() - startNs) / 1_000_000_000.0)
        let iops = Double(totalOps) / elapsed
        let mbps = (Double(totalOps) * Double(safeBlock) / 1_048_576.0) / elapsed
        onTick(iops, mbps)
        return Random4KRawOutput(iops: iops, mbps: mbps, latenciesUs: totalLatenciesUs)
    }

    static func currentThermalLevel() -> Int {
        switch ProcessInfo.processInfo.thermalState {
        case .nominal: return 0
        case .fair: return 1
        case .serious: return 2
        case .critical: return 3
        @unknown default: return 0
        }
    }

    static func sleepInterruptibly(seconds: Double, token: CancellationToken) throws {
        let end = POSIXFileIO.monotonicNanoseconds() + UInt64(seconds * 1_000_000_000.0)
        while POSIXFileIO.monotonicNanoseconds() < end {
            if token.isCancelled || Task.isCancelled { throw POSIXIOError.cancelled }
            Thread.sleep(forTimeInterval: 0.1)
        }
    }

    static func downsampleSamples(_ samples: [SpeedSample], maxCount: Int) -> [SpeedSample] {
        guard samples.count > maxCount, maxCount > 2 else { return samples }
        let step = Double(samples.count - 1) / Double(maxCount - 1)
        return (0..<maxCount).map { idx in
            let i = Int(round(Double(idx) * step))
            return samples[min(max(i, 0), samples.count - 1)]
        }
    }

    private static func findLargestReadableFile(under rootURL: URL, minSizeBytes: Int64) -> URL? {
        let fm = FileManager.default
        guard let enumerator = fm.enumerator(
            at: rootURL,
            includingPropertiesForKeys: [.isRegularFileKey, .fileSizeKey],
            options: [.skipsHiddenFiles, .skipsPackageDescendants]
        ) else { return nil }

        var bestURL: URL?
        var bestSize: Int64 = minSizeBytes - 1
        var checked = 0
        for case let fileURL as URL in enumerator {
            checked += 1
            if checked > 400 { break }
            if let values = try? fileURL.resourceValues(forKeys: [.isRegularFileKey, .fileSizeKey]),
               values.isRegularFile == true,
               let size = values.fileSize.map({ Int64($0) }),
               size > bestSize {
                bestSize = size
                bestURL = fileURL
            }
        }
        return bestURL
    }
}
