import Darwin
import Foundation

struct DiagnosticsProgress: Sendable {
    let stepName: String
    let fractionCompleted: Double
    let liveMBps: Double
}

enum ConnectionDiagnosticsEngine {
    static func run(
        rootURL: URL,
        metadata: VolumeMetadata,
        hostPortSpec: HostUSBPortSpec,
        token: CancellationToken,
        onProgress: @escaping @Sendable (DiagnosticsProgress) -> Void
    ) async throws -> ConnectionDiagnosisResult {
        try await BenchmarkEngine.runOnIOQueue {
            try executeSync(
                rootURL: rootURL,
                metadata: metadata,
                hostPortSpec: hostPortSpec,
                token: token,
                onProgress: onProgress
            )
        }
    }

    private static func executeSync(
        rootURL: URL,
        metadata: VolumeMetadata,
        hostPortSpec: HostUSBPortSpec,
        token: CancellationToken,
        onProgress: @escaping @Sendable (DiagnosticsProgress) -> Void
    ) throws -> ConnectionDiagnosisResult {
        let startNs = POSIXFileIO.monotonicNanoseconds()
        var seqWriteMBps = 0.0
        var seqReadMBps = 0.0
        var burstSamples: [SpeedSample] = []
        var burstLatenciesMs: [Double] = []

        if !metadata.isReadOnly {
            let workDir = try POSIXFileIO.workingDirectory(for: rootURL)
            defer { POSIXFileIO.cleanupTempArtifacts(under: rootURL) }

            let (_, avail) = POSIXFileIO.capacityInfo(at: rootURL)
            let testBytes: Int64 = min(256 * 1_048_576, max(32 * 1_048_576, avail / 4))
            guard avail >= testBytes + 32 * 1_048_576 || avail == 0 else {
                throw POSIXIOError.insufficientSpace(requiredBytes: testBytes + 32 * 1_048_576, availableBytes: avail)
            }

            // Step 1: Peak Sequential Write
            onProgress(DiagnosticsProgress(stepName: "1/3 测量链路峰值写入带宽...", fractionCompleted: 0.15, liveMBps: 0))
            let seqPrefix = workDir.appendingPathComponent("fg_diag_seq").path
            let wOut = try BenchmarkEngine.runSequentialWrite(
                pathPrefix: seqPrefix,
                totalBytes: testBytes,
                blockSizeBytes: 4 * 1_048_576,
                noCache: true,
                syncPolicy: .fsyncEnd,
                isFAT32: metadata.isFAT32Limited,
                token: token,
                startNs: startNs,
                onSample: { sample in
                    onProgress(DiagnosticsProgress(
                        stepName: "1/3 测量链路峰值写入带宽...",
                        fractionCompleted: 0.25,
                        liveMBps: sample.instantMBps
                    ))
                }
            )
            seqWriteMBps = wOut.mbps

            // Step 2: Peak Sequential Read
            onProgress(DiagnosticsProgress(stepName: "2/3 测量链路峰值读取带宽...", fractionCompleted: 0.45, liveMBps: 0))
            seqReadMBps = try BenchmarkEngine.runSequentialRead(
                segmentPaths: wOut.segmentPaths,
                blockSizeBytes: 4 * 1_048_576,
                noCache: true,
                token: token,
                startNs: startNs,
                onSample: { sample in
                    onProgress(DiagnosticsProgress(
                        stepName: "2/3 测量链路峰值读取带宽...",
                        fractionCompleted: 0.60,
                        liveMBps: sample.instantMBps
                    ))
                }
            )
            for p in wOut.segmentPaths {
                try? FileManager.default.removeItem(atPath: p)
            }

            // Step 3: 80x 1MB Burst Jitter & Micro-Stutter Probe
            onProgress(DiagnosticsProgress(stepName: "3/3 检测总线抖动与供电掉速卡顿...", fractionCompleted: 0.72, liveMBps: 0))
            let burstPath = workDir.appendingPathComponent("fg_diag_burst.tmp").path
            defer { try? FileManager.default.removeItem(atPath: burstPath) }

            let burstCount = 80
            let burstChunk = 1_048_576
            let buffer = AlignedBuffer(byteCount: burstChunk)
            buffer.fillHighEntropy(seed: 0x3344_5566_7788)

            let fd = try POSIXFileIO.openFile(
                path: burstPath,
                flags: O_CREAT | O_WRONLY | O_TRUNC,
                noCache: true,
                disableReadAhead: true
            )
            defer { POSIXFileIO.closeFile(fd) }

            for idx in 0..<burstCount {
                if token.isCancelled || Task.isCancelled { throw POSIXIOError.cancelled }
                buffer.stampPageSalts(baseCounter: UInt64(idx + 1))
                let tA = POSIXFileIO.monotonicNanoseconds()
                try POSIXFileIO.writeAll(fd: fd, buffer: buffer.rawPointer, count: burstChunk)
                let tB = POSIXFileIO.monotonicNanoseconds()

                let dtSec = max(0.00001, Double(tB - tA) / 1_000_000_000.0)
                let latMs = dtSec * 1000.0
                let instMBps = 1.0 / dtSec
                burstLatenciesMs.append(latMs)
                burstSamples.append(SpeedSample(
                    elapsedSeconds: Double(tB - startNs) / 1_000_000_000.0,
                    writtenGB: Double(idx + 1) / 1000.0,
                    instantMBps: instMBps,
                    rollingAvgMBps: instMBps,
                    thermalLevel: BenchmarkEngine.currentThermalLevel(),
                    latencyMs: latMs
                ))

                if idx % 8 == 0 {
                    onProgress(DiagnosticsProgress(
                        stepName: "3/3 检测总线抖动与供电掉速卡顿 (\(idx + 1)/\(burstCount))...",
                        fractionCompleted: 0.72 + 0.25 * (Double(idx) / Double(burstCount)),
                        liveMBps: instMBps
                    ))
                }
            }
            try POSIXFileIO.syncFile(fd: fd, policy: .fsyncEnd)
        } else {
            // Read-only probe (e.g. NTFS external volume)
            onProgress(DiagnosticsProgress(stepName: "检测到只读卷，执行只读链路评估...", fractionCompleted: 0.4, liveMBps: 0))
            if let roFile = findReadableFile(under: rootURL) {
                seqReadMBps = try BenchmarkEngine.runSequentialRead(
                    segmentPaths: [roFile.path],
                    blockSizeBytes: 4 * 1_048_576,
                    noCache: true,
                    token: token,
                    startNs: startNs,
                    onSample: { _ in }
                )
            }
        }

        let peakThroughput = max(seqReadMBps, seqWriteMBps)
        let estimatedTier: LinkSpeedTier
        if peakThroughput < 55 {
            estimatedTier = .usb2
        } else if peakThroughput < 180 {
            estimatedTier = .uhs1OrLimited
        } else if peakThroughput < 580 {
            estimatedTier = .usb3Gen1
        } else if peakThroughput < 1250 {
            estimatedTier = .usb3Gen2
        } else {
            estimatedTier = .usb4Thunderbolt
        }

        // Jitter & stutter computation
        let latSorted = burstLatenciesMs.sorted()
        let latMedian = StatisticsCalculator.percentile(latSorted, p: 0.5)
        let latAvg = burstLatenciesMs.isEmpty ? 0 : burstLatenciesMs.reduce(0, +) / Double(burstLatenciesMs.count)
        let latP99 = StatisticsCalculator.percentile(latSorted, p: 0.99)
        let speedSummary = StatisticsCalculator.summarize(burstSamples.map(\.instantMBps))
        let stutterThreshold = max(15.0, latMedian * 4.5)
        let stutterCount = burstLatenciesMs.filter { $0 > stutterThreshold }.count

        // Bottleneck diagnosis
        let hostPortBottleneck = metadata.isInternal ? false : (hostPortSpec.isUSB2Limited && estimatedTier == .usb2)
        let cableSuspected: Bool
        if metadata.isInternal {
            cableSuspected = false
        } else if !hostPortSpec.isUSB2Limited && (estimatedTier == .usb2 || estimatedTier == .uhs1OrLimited) {
            cableSuspected = true
        } else if hostPortSpec == .usbC3Gen2 && estimatedTier == .usb3Gen1 && seqReadMBps < 500 {
            cableSuspected = true
        } else {
            cableSuspected = false
        }

        // Filesystem audit
        var fsAudit: [String] = []
        let fs = metadata.fileSystemType
        fsAudit.append("文件系统：\(fs)")
        if metadata.isReadOnly {
            fsAudit.append("只读状态：检测到仅可读权限（常见于 NTFS 驱动或硬件写保护），iOS 无法向该卷写入。")
        } else {
            fsAudit.append("读写权限：正常可读写")
        }
        if metadata.isFAT32Limited {
            fsAudit.append("警告：FAT32 存在单文件 4 GB 上限，ProRes 视频录制或大镜像拷贝将被强制截断。")
        } else if fs == "exFAT" {
            fsAudit.append("exFAT 兼容性极佳（iOS / macOS / Windows 通用），无 4 GB 单文件限制；移除外设前请先安全弹出。")
        } else if fs == "APFS" {
            fsAudit.append("APFS 苹果原生格式，支持快照、克隆与高并发低延迟。")
        }

        let proRes = NANDTypeInferencer.evaluateProResReadiness(
            sustainedWriteMBps: seqWriteMBps,
            peakWriteMBps: seqWriteMBps,
            isExternal: !metadata.isInternal,
            fileSystemType: fs
        )

        // Health score 0-100
        var score = 100
        if estimatedTier == .usb2 { score -= 45 }
        else if estimatedTier == .uhs1OrLimited { score -= 25 }
        else if estimatedTier == .usb3Gen1 && hostPortSpec == .usbC3Gen2 { score -= 12 }

        if metadata.isReadOnly { score -= 25 }
        if metadata.isFAT32Limited { score -= 18 }
        if stutterCount >= 5 { score -= 18 }
        else if stutterCount >= 2 { score -= 8 }
        if speedSummary.cvPercent >= 25 { score -= 15 }
        else if speedSummary.cvPercent >= 12 { score -= 7 }
        score = min(max(score, 10), 100)

        var recommendations: [String] = []
        if hostPortBottleneck {
            recommendations.append("本机接口为 \(hostPortSpec.displayName)，硬件总线上限约 35–45 MB/s，非线材或硬盘故障。")
        } else if cableSuspected {
            if estimatedTier == .usb2 {
                recommendations.append("检测到高速主机口仅跑出 USB 2.0 速率（~\(Int(peakThroughput)) MB/s）！极可能使用了纯充电线（仅含 USB 2.0 芯线）或老旧 Hub，请更换标注 10Gbps/20Gbps 的全功能数据线。")
            } else {
                recommendations.append("当前协商速率约 \(estimatedTier.shortName)，若确认使用的是 10Gbps SSD，建议排查是否为 5Gbps 线缆、扩展坞降速或硬盘盒桥接芯片限制。")
            }
        }
        if stutterCount >= 2 {
            recommendations.append("检测到 \(stutterCount) 次突发微卡顿（P99 延迟达 \(String(format: "%.1f", latP99)) ms），可能存在 USB 供电不足或接触不良，高负载建议接入带 PD 供电的 Hub。")
        }
        if metadata.isFAT32Limited {
            recommendations.append("建议在电脑端将硬盘格式化为 exFAT 或 APFS（苹果生态专用）以解除 4 GB 单文件限制。")
        }
        if metadata.isReadOnly {
            recommendations.append("NTFS 在 iOS 上仅支持只读，若需读写及外录视频请备份数据后格式化为 exFAT。")
        }
        if recommendations.isEmpty {
            recommendations.append("连接链路、总线协商带宽与供电稳定性均处于优秀状态，可直接用于高速传输与外录作业。")
        }

        let verdict: String
        if metadata.isInternal {
            verdict = String(format: "内置卷快速探测：读 %.0f MB/s / 写 %.0f MB/s（此诊断模块主要针对外接 USB-C / Lightning 存储）。", seqReadMBps, seqWriteMBps)
        } else if hostPortBottleneck {
            verdict = "主机接口受限于 USB 2.0 (480 Mbps)，外设链路已达主机上限。"
        } else if cableSuspected {
            verdict = String(format: "疑似线缆/转接器降速瓶颈！本机支持 10Gbps，实测仅协商在 %@。", estimatedTier.shortName)
        } else {
            verdict = String(format: "外接链路状态良好（协商等级：%@），读 %.0f MB/s / 写 %.0f MB/s，微卡顿 %d 次。", estimatedTier.shortName, seqReadMBps, seqWriteMBps, stutterCount)
        }

        return ConnectionDiagnosisResult(
            volumeMetadata: metadata,
            hostPortSpec: hostPortSpec,
            estimatedTier: estimatedTier,
            peakSeqReadMBps: seqReadMBps,
            peakSeqWriteMBps: seqWriteMBps,
            burstLatencyAvgMs: latAvg,
            burstLatencyP99Ms: latP99,
            stutterCount: stutterCount,
            jitterCVPercent: speedSummary.cvPercent,
            burstSamples: burstSamples,
            cableBottleneckSuspected: cableSuspected,
            hostPortBottleneck: hostPortBottleneck,
            fileSystemAudit: fsAudit,
            proResReadiness: proRes,
            healthScore: score,
            verdict: verdict,
            recommendations: recommendations
        )
    }

    private static func findReadableFile(under rootURL: URL) -> URL? {
        let fm = FileManager.default
        guard let en = fm.enumerator(
            at: rootURL,
            includingPropertiesForKeys: [.isRegularFileKey, .fileSizeKey],
            options: [.skipsHiddenFiles, .skipsPackageDescendants]
        ) else { return nil }
        var best: URL?
        var bestSize: Int64 = 1_048_576
        var count = 0
        for case let url as URL in en {
            count += 1
            if count > 200 { break }
            if let v = try? url.resourceValues(forKeys: [.isRegularFileKey, .fileSizeKey]),
               v.isRegularFile == true,
               let s = v.fileSize.map({ Int64($0) }),
               s > bestSize {
                bestSize = s
                best = url
            }
        }
        return best
    }
}
