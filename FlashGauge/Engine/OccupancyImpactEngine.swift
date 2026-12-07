import Darwin
import Foundation

struct OccupancyProgress: Sendable {
    let stageName: String
    let currentTargetPercent: Double
    let actualOccupancyPercent: Double
    let fractionCompleted: Double
    let completedPoints: [OccupancyPoint]
}

enum OccupancyImpactEngine {
    static func run(
        rootURL: URL,
        metadata: VolumeMetadata,
        targetCheckpoints: [Double],
        token: CancellationToken,
        onProgress: @escaping @Sendable (OccupancyProgress) -> Void
    ) async throws -> OccupancyTestResult {
        if metadata.isReadOnly {
            throw POSIXIOError.readOnlyVolume
        }

        return try await BenchmarkEngine.runOnIOQueue {
            try executeSync(
                rootURL: rootURL,
                metadata: metadata,
                targetCheckpoints: targetCheckpoints,
                token: token,
                onProgress: onProgress
            )
        }
    }

    private static func executeSync(
        rootURL: URL,
        metadata: VolumeMetadata,
        targetCheckpoints: [Double],
        token: CancellationToken,
        onProgress: @escaping @Sendable (OccupancyProgress) -> Void
    ) throws -> OccupancyTestResult {
        let initialCap = POSIXFileIO.capacityInfo(at: rootURL)
        guard initialCap.totalBytes > 0 else {
            throw POSIXIOError.invalidConfiguration("无法获取当前存储卷的总容量与可用空间。")
        }

        let safetyReserveBytes: Int64 = metadata.isInternal ? 2_000_000_000 : 512_000_000
        let miniBenchBytes: Int64 = min(128 * 1_048_576, max(32 * 1_048_576, (initialCap.availableBytes - safetyReserveBytes) / 4))
        guard initialCap.availableBytes > safetyReserveBytes + miniBenchBytes else {
            throw POSIXIOError.insufficientSpace(
                requiredBytes: safetyReserveBytes + miniBenchBytes,
                availableBytes: initialCap.availableBytes
            )
        }

        let baselineOcc = Double(initialCap.totalBytes - initialCap.availableBytes) / Double(initialCap.totalBytes) * 100.0
        let validTargets = targetCheckpoints
            .map { min(max($0, baselineOcc + 2.0), 96.0) }
            .filter { targetPct in
                let targetFree = Int64(Double(initialCap.totalBytes) * (1.0 - targetPct / 100.0))
                let effectiveFree = max(targetFree, safetyReserveBytes)
                let actualPct = Double(initialCap.totalBytes - effectiveFree) / Double(initialCap.totalBytes) * 100.0
                return actualPct > baselineOcc + 1.5
            }
            .sorted()

        let workDir = try POSIXFileIO.workingDirectory(for: rootURL)
        defer {
            POSIXFileIO.cleanupTempArtifacts(under: rootURL)
        }

        let totalStages = 1 + validTargets.count
        var points: [OccupancyPoint] = []

        func checkCancel() throws {
            if token.isCancelled || Task.isCancelled {
                throw POSIXIOError.cancelled
            }
        }

        // Baseline measurement
        onProgress(OccupancyProgress(
            stageName: String(format: "基准状态测试（当前占用 %.1f%%）", baselineOcc),
            currentTargetPercent: baselineOcc,
            actualOccupancyPercent: baselineOcc,
            fractionCompleted: 0.05,
            completedPoints: []
        ))
        let baseMetrics = try runMiniBench(
            workDir: workDir,
            benchBytes: miniBenchBytes,
            tag: "base",
            token: token
        )
        let basePoint = OccupancyPoint(
            targetOccupancyPercent: baselineOcc,
            actualOccupancyPercent: baselineOcc,
            seqWriteMBps: baseMetrics.seqW,
            seqReadMBps: baseMetrics.seqR,
            rand4KWriteIOPS: baseMetrics.r4kW,
            rand4KReadIOPS: baseMetrics.r4kR,
            isBaseline: true
        )
        points.append(basePoint)

        // Incremental ballast filling
        var ballastSegIdx = 0
        var ballastCounter: UInt64 = 100
        let ballastSegmentMax: Int64 = metadata.isFAT32Limited ? 1_024 * 1_048_576 : 1_024 * 1_048_576
        let ballastChunk = 4 * 1_048_576
        let ballastBuffer = AlignedBuffer(byteCount: ballastChunk)
        ballastBuffer.fillHighEntropy(seed: 0xDEAD_BEEF_CAFE_0001)

        for (idx, targetPct) in validTargets.enumerated() {
            try checkCancel()

            let capNow = POSIXFileIO.capacityInfo(at: rootURL)
            let targetFree = max(
                safetyReserveBytes + miniBenchBytes,
                Int64(Double(capNow.totalBytes) * (1.0 - targetPct / 100.0))
            )
            var bytesToFill = max(0, capNow.availableBytes - targetFree)

            while bytesToFill > 16 * 1_048_576 {
                try checkCancel()
                let segBytes = min(bytesToFill, ballastSegmentMax)
                let segPath = workDir.appendingPathComponent("fg_ballast_\(ballastSegIdx).tmp").path
                ballastSegIdx += 1

                let fd = try POSIXFileIO.openFile(
                    path: segPath,
                    flags: O_CREAT | O_WRONLY | O_TRUNC,
                    noCache: true,
                    disableReadAhead: true
                )
                defer { POSIXFileIO.closeFile(fd) }

                var written: Int64 = 0
                while written < segBytes {
                    try checkCancel()
                    let chunk = Int(min(Int64(ballastChunk), segBytes - written))
                    ballastBuffer.stampPageSalts(baseCounter: ballastCounter)
                    try POSIXFileIO.writeAll(fd: fd, buffer: ballastBuffer.rawPointer, count: chunk)
                    ballastCounter &+= 1
                    written += Int64(chunk)

                    if written % (64 * 1_048_576) == 0 {
                        let curCap = POSIXFileIO.capacityInfo(at: rootURL)
                        let curOcc = Double(curCap.totalBytes - curCap.availableBytes) / Double(max(curCap.totalBytes, 1)) * 100.0
                        onProgress(OccupancyProgress(
                            stageName: String(format: "写入高熵填充数据至 %.0f%%（当前 %.1f%%）...", targetPct, curOcc),
                            currentTargetPercent: targetPct,
                            actualOccupancyPercent: curOcc,
                            fractionCompleted: (Double(idx) + 0.5) / Double(totalStages),
                            completedPoints: points
                        ))
                    }
                }
                try POSIXFileIO.syncFile(fd: fd, policy: .fsyncEnd)
                bytesToFill -= segBytes
            }

            let capAfter = POSIXFileIO.capacityInfo(at: rootURL)
            let actualOcc = Double(capAfter.totalBytes - capAfter.availableBytes) / Double(max(capAfter.totalBytes, 1)) * 100.0

            onProgress(OccupancyProgress(
                stageName: String(format: "在 %.1f%% 占用率下执行性能采样...", actualOcc),
                currentTargetPercent: targetPct,
                actualOccupancyPercent: actualOcc,
                fractionCompleted: (Double(idx) + 0.85) / Double(totalStages),
                completedPoints: points
            ))

            let metrics = try runMiniBench(
                workDir: workDir,
                benchBytes: miniBenchBytes,
                tag: "occ\(idx)",
                token: token
            )
            points.append(OccupancyPoint(
                targetOccupancyPercent: targetPct,
                actualOccupancyPercent: actualOcc,
                seqWriteMBps: metrics.seqW,
                seqReadMBps: metrics.seqR,
                rand4KWriteIOPS: metrics.r4kW,
                rand4KReadIOPS: metrics.r4kR,
                isBaseline: false
            ))
        }

        // Compute degradation knee and drop metrics
        let lastPoint = points.last ?? basePoint
        let seqDrop = basePoint.seqWriteMBps > 0
            ? max(0, (basePoint.seqWriteMBps - lastPoint.seqWriteMBps) / basePoint.seqWriteMBps * 100.0)
            : 0
        let randDrop = basePoint.rand4KWriteIOPS > 0
            ? max(0, (basePoint.rand4KWriteIOPS - lastPoint.rand4KWriteIOPS) / basePoint.rand4KWriteIOPS * 100.0)
            : 0

        let knee = points.first(where: { pt in
            guard !pt.isBaseline else { return false }
            let seqRatio = basePoint.seqWriteMBps > 0 ? (basePoint.seqWriteMBps - pt.seqWriteMBps) / basePoint.seqWriteMBps : 0
            let randRatio = basePoint.rand4KWriteIOPS > 0 ? (basePoint.rand4KWriteIOPS - pt.rand4KWriteIOPS) / basePoint.rand4KWriteIOPS : 0
            return seqRatio >= 0.15 || randRatio >= 0.15
        })?.actualOccupancyPercent

        let summary: String
        let recommendation: String
        if points.count <= 1 {
            summary = String(format: "当前已用空间高达 %.1f%%，安全余量不足以进一步填充，仅完成基线采样。", baselineOcc)
            recommendation = "建议先清理部分文件以恢复至少 15%–20% 的可用空间。"
        } else if let kneePct = knee {
            summary = String(
                format: "满盘衰减测试完成：占用率达到 %.1f%% 时出现明显性能拐点（≥15%% 衰减），满载时顺序写入下降 %.1f%%、随机 4K 写入下降 %.1f%%。",
                kneePct,
                seqDrop,
                randDrop
            )
            recommendation = String(
                format: "建议将此存储设备的日常空间占用率控制在 %.0f%% 以内，保留足够空闲块用于动态 SLC 与垃圾回收。",
                max(60, kneePct - 5)
            )
        } else {
            summary = String(
                format: "从 %.1f%% 填充至 %.1f%% 期间表现稳健：顺序写入变化 %.1f%%，随机 4K 写入变化 %.1f%%，未出现显著断崖。",
                basePoint.actualOccupancyPercent,
                lastPoint.actualOccupancyPercent,
                seqDrop,
                randDrop
            )
            recommendation = "主控在较高占用率下仍保有良好的空闲块调度，但仍建议长期预留 ≥ 15% 可用空间。"
        }

        return OccupancyTestResult(
            points: points,
            degradationKneePercent: knee,
            seqWriteDropPercent: seqDrop,
            rand4KWriteDropPercent: randDrop,
            summary: summary,
            recommendation: recommendation
        )
    }

    private struct MiniBenchOutput {
        let seqW: Double
        let seqR: Double
        let r4kW: Double
        let r4kR: Double
    }

    private static func runMiniBench(
        workDir: URL,
        benchBytes: Int64,
        tag: String,
        token: CancellationToken
    ) throws -> MiniBenchOutput {
        let seqPrefix = workDir.appendingPathComponent("fg_occ_seq_\(tag)").path
        let randPath = workDir.appendingPathComponent("fg_occ_rand_\(tag).tmp").path
        defer {
            try? FileManager.default.removeItem(atPath: "\(seqPrefix)_s0.tmp")
            try? FileManager.default.removeItem(atPath: randPath)
        }

        let seqWOut = try BenchmarkEngine.runSequentialWrite(
            pathPrefix: seqPrefix,
            totalBytes: benchBytes,
            blockSizeBytes: 1_048_576,
            noCache: true,
            syncPolicy: .fsyncEnd,
            isFAT32: false,
            token: token,
            startNs: POSIXFileIO.monotonicNanoseconds(),
            onSample: { _ in }
        )
        let seqR = try BenchmarkEngine.runSequentialRead(
            segmentPaths: seqWOut.segmentPaths,
            blockSizeBytes: 1_048_576,
            noCache: true,
            token: token,
            startNs: POSIXFileIO.monotonicNanoseconds(),
            onSample: { _ in }
        )
        for p in seqWOut.segmentPaths {
            try? FileManager.default.removeItem(atPath: p)
        }

        let randBytes = min(benchBytes, 64 * 1_048_576)
        try POSIXFileIO.preallocateOrWriteFile(
            path: randPath,
            byteCount: randBytes,
            chunkSize: 1_048_576,
            noCache: true,
            syncOnFinish: .fsyncEnd
        )
        let r4kW = try BenchmarkEngine.runRandom4K(
            path: randPath,
            fileBytes: randBytes,
            blockSize: 4096,
            isWrite: true,
            queueDepth: 4,
            durationSeconds: 2.0,
            noCache: true,
            syncPolicy: .fsyncEnd,
            token: token,
            onTick: { _, _ in }
        )
        let r4kR = try BenchmarkEngine.runRandom4K(
            path: randPath,
            fileBytes: randBytes,
            blockSize: 4096,
            isWrite: false,
            queueDepth: 4,
            durationSeconds: 2.0,
            noCache: true,
            syncPolicy: .none,
            token: token,
            onTick: { _, _ in }
        )

        return MiniBenchOutput(seqW: seqWOut.mbps, seqR: seqR, r4kW: r4kW.iops, r4kR: r4kR.iops)
    }
}
