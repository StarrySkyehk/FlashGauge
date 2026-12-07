import Darwin
import Foundation

struct ScenarioProgress: Sendable {
    let currentKind: ScenarioKind
    let completedCount: Int
    let totalCount: Int
    let statusMessage: String
}

enum ScenarioSimulatorEngine {
    static func runSuite(
        rootURL: URL,
        metadata: VolumeMetadata,
        kinds: [ScenarioKind] = ScenarioKind.allCases,
        token: CancellationToken,
        onProgress: @escaping @Sendable (ScenarioProgress) -> Void
    ) async throws -> ScenarioSuiteResult {
        if metadata.isReadOnly {
            throw POSIXIOError.readOnlyVolume
        }

        return try await BenchmarkEngine.runOnIOQueue {
            try executeSync(
                rootURL: rootURL,
                metadata: metadata,
                kinds: kinds,
                token: token,
                onProgress: onProgress
            )
        }
    }

    private static func executeSync(
        rootURL: URL,
        metadata: VolumeMetadata,
        kinds: [ScenarioKind],
        token: CancellationToken,
        onProgress: @escaping @Sendable (ScenarioProgress) -> Void
    ) throws -> ScenarioSuiteResult {
        let startNs = POSIXFileIO.monotonicNanoseconds()
        let (_, avail) = POSIXFileIO.capacityInfo(at: rootURL)
        let safetyReserve: Int64 = metadata.isInternal ? 1_000_000_000 : 128_000_000
        let safeAvail = avail > 0 ? max(0, avail - safetyReserve) : 2_000_000_000

        guard safeAvail >= 128 * 1_048_576 else {
            throw POSIXIOError.insufficientSpace(requiredBytes: 128 * 1_048_576 + safetyReserve, availableBytes: avail)
        }

        let workDir = try POSIXFileIO.workingDirectory(for: rootURL)
        defer { POSIXFileIO.cleanupTempArtifacts(under: rootURL) }

        var results: [ScenarioItemResult] = []
        let total = max(kinds.count, 1)

        for (index, kind) in kinds.enumerated() {
            if token.isCancelled || Task.isCancelled { throw POSIXIOError.cancelled }
            onProgress(ScenarioProgress(
                currentKind: kind,
                completedCount: index,
                totalCount: total,
                statusMessage: "正在运行：\(kind.title)..."
            ))

            let item = try runSingleScenario(
                kind: kind,
                workDir: workDir,
                safeAvail: safeAvail,
                token: token
            )
            results.append(item)
        }

        let overall = results.isEmpty ? 0 : Int(round(Double(results.map(\.score).reduce(0, +)) / Double(results.count)))
        let overallVerdict: String
        if overall >= 85 {
            overallVerdict = "全场景表现卓越，足以应付高码率外录、大型游戏与高频多文件读写。"
        } else if overall >= 68 {
            overallVerdict = "综合体验良好，日常应用与常规视频导出流畅，极高码率连续场景需留意散热或缓存边界。"
        } else if overall >= 48 {
            overallVerdict = "表现中等，小文件随机或高码率视频流可能出现可感知的等待或卡顿。"
        } else {
            overallVerdict = "综合瓶颈较明显，建议仅用于冷备份或文档交换，不适合重载读写。"
        }

        let totalDuration = Double(POSIXFileIO.monotonicNanoseconds() - startNs) / 1_000_000_000.0
        onProgress(ScenarioProgress(
            currentKind: kinds.last ?? .proRes4K60,
            completedCount: total,
            totalCount: total,
            statusMessage: "场景测试集已完成"
        ))

        return ScenarioSuiteResult(
            items: results,
            overallScore: overall,
            overallVerdict: overallVerdict,
            totalDurationSeconds: totalDuration
        )
    }

    private static func runSingleScenario(
        kind: ScenarioKind,
        workDir: URL,
        safeAvail: Int64,
        token: CancellationToken
    ) throws -> ScenarioItemResult {
        switch kind {
        case .proRes4K60:
            return try runProResScenario(workDir: workDir, safeAvail: safeAvail, token: token)
        case .rawPhotoBurst:
            return try runRawBurstScenario(workDir: workDir, safeAvail: safeAvail, token: token)
        case .gameAssetLoad:
            return try runGameLoadScenario(workDir: workDir, safeAvail: safeAvail, token: token)
        case .photoLibrarySmallFiles:
            return try runSmallFilesScenario(workDir: workDir, token: token)
        case .largeFileCopy:
            return try runLargeCopyScenario(workDir: workDir, safeAvail: safeAvail, token: token)
        }
    }

    // 1. ProRes 4K60 Video Stream (~1 GB or ~7s, per-second bucket floor)
    private static func runProResScenario(workDir: URL, safeAvail: Int64, token: CancellationToken) throws -> ScenarioItemResult {
        let path = workDir.appendingPathComponent("fg_sc_prores.tmp").path
        defer { try? FileManager.default.removeItem(atPath: path) }

        let targetBytes = min(1_024 * 1_048_576, max(128 * 1_048_576, safeAvail / 3))
        let chunkSize = 4 * 1_048_576
        let buffer = AlignedBuffer(byteCount: chunkSize)
        buffer.fillHighEntropy(seed: 0xAA11_BB22)

        let fd = try POSIXFileIO.openFile(path: path, flags: O_CREAT | O_WRONLY | O_TRUNC, noCache: true, disableReadAhead: true)
        defer { POSIXFileIO.closeFile(fd) }

        let t0 = POSIXFileIO.monotonicNanoseconds()
        var bucketStartNs = t0
        var bucketBytes: Int64 = 0
        var bucketRates: [Double] = []
        var totalWritten: Int64 = 0
        var salt: UInt64 = 1

        while totalWritten < targetBytes {
            if token.isCancelled || Task.isCancelled { throw POSIXIOError.cancelled }
            let elapsedTotal = Double(POSIXFileIO.monotonicNanoseconds() - t0) / 1_000_000_000.0
            if elapsedTotal > 8.5 && bucketRates.count >= 4 { break }

            let chunk = Int(min(Int64(chunkSize), targetBytes - totalWritten))
            buffer.stampPageSalts(baseCounter: salt)
            try POSIXFileIO.writeAll(fd: fd, buffer: buffer.rawPointer, count: chunk)
            salt &+= 1
            totalWritten += Int64(chunk)
            bucketBytes += Int64(chunk)

            let now = POSIXFileIO.monotonicNanoseconds()
            let dt = Double(now - bucketStartNs) / 1_000_000_000.0
            if dt >= 1.0 {
                bucketRates.append((Double(bucketBytes) / 1_048_576.0) / dt)
                bucketStartNs = now
                bucketBytes = 0
            }
        }
        try POSIXFileIO.syncFile(fd: fd, policy: .fsyncEnd)
        let totalTime = max(0.01, Double(POSIXFileIO.monotonicNanoseconds() - t0) / 1_000_000_000.0)
        if bucketBytes > 0 {
            let remDt = max(0.2, Double(POSIXFileIO.monotonicNanoseconds() - bucketStartNs) / 1_000_000_000.0)
            if remDt >= 0.35 || bucketRates.isEmpty {
                bucketRates.append((Double(bucketBytes) / 1_048_576.0) / remDt)
            }
        }

        let avgMBps = (Double(totalWritten) / 1_048_576.0) / totalTime
        let minBucket = bucketRates.min() ?? avgMBps
        let dropFramesRisk = bucketRates.filter { $0 < 220.0 }.count
        let passed = minBucket >= 220.0
        let score = min(100, max(10, Int(round(min(minBucket / 440.0, 1.0) * 65.0 + min(avgMBps / 600.0, 1.0) * 35.0))))
        let verdict = passed
            ? String(format: "最低每秒稳态 %.0f MB/s ≥ 220 MB/s，满足 ProRes 4K60 零掉帧录制要求。", minBucket)
            : String(format: "最低每秒速度曾跌至 %.0f MB/s（低于 220 MB/s 阈值，触发 %d 次低谷），4K60 存在掉帧风险。", minBucket, dropFramesRisk)

        return ScenarioItemResult(
            kind: .proRes4K60,
            title: ScenarioKind.proRes4K60.title,
            primaryMetricLabel: "最低秒级稳态",
            primaryMetricValue: String(format: "%.0f MB/s", minBucket),
            secondaryDetails: [
                String(format: "平均码流吞吐：%.0f MB/s", avgMBps),
                String(format: "低于 220 MB/s 风险秒数：%d 秒", dropFramesRisk),
                String(format: "累计写入测试量：%.0f MB", Double(totalWritten) / 1_048_576.0)
            ],
            score: score,
            passed: passed,
            verdict: verdict,
            durationSeconds: totalTime
        )
    }

    // 2. RAW Photo Burst (24 x 32 MB files with per-file fsync)
    private static func runRawBurstScenario(workDir: URL, safeAvail: Int64, token: CancellationToken) throws -> ScenarioItemResult {
        let burstDir = workDir.appendingPathComponent("fg_sc_raw", isDirectory: true)
        try FileManager.default.createDirectory(at: burstDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: burstDir) }

        let fileSize = 32 * 1_048_576
        let maxFrames = min(24, max(4, Int(safeAvail / Int64(fileSize) / 2)))
        let buffer = AlignedBuffer(byteCount: 1_048_576)
        buffer.fillHighEntropy(seed: 0x5511_2233)

        let t0 = POSIXFileIO.monotonicNanoseconds()
        var salt: UInt64 = 1
        for i in 0..<maxFrames {
            if token.isCancelled || Task.isCancelled { throw POSIXIOError.cancelled }
            let path = burstDir.appendingPathComponent("raw_\(i).dng").path
            let fd = try POSIXFileIO.openFile(path: path, flags: O_CREAT | O_WRONLY | O_TRUNC, noCache: true, disableReadAhead: true)
            for _ in 0..<(fileSize / 1_048_576) {
                buffer.stampPageSalts(baseCounter: salt)
                try POSIXFileIO.writeAll(fd: fd, buffer: buffer.rawPointer, count: 1_048_576)
                salt &+= 1
            }
            try POSIXFileIO.syncFile(fd: fd, policy: .fsyncEnd)
            POSIXFileIO.closeFile(fd)
        }
        let elapsed = max(0.01, Double(POSIXFileIO.monotonicNanoseconds() - t0) / 1_000_000_000.0)
        let fps = Double(maxFrames) / elapsed
        let mbps = (Double(maxFrames * fileSize) / 1_048_576.0) / elapsed
        let passed = fps >= 4.0
        let score = min(100, max(15, Int(round(min(fps / 15.0, 1.0) * 100.0))))

        return ScenarioItemResult(
            kind: .rawPhotoBurst,
            title: ScenarioKind.rawPhotoBurst.title,
            primaryMetricLabel: "有效连拍落盘",
            primaryMetricValue: String(format: "%.1f fps", fps),
            secondaryDetails: [
                String(format: "吞吐速率：%.0f MB/s", mbps),
                String(format: "完成 %d 张 32MB RAW 用时：%.2f s", maxFrames, elapsed)
            ],
            score: score,
            passed: passed,
            verdict: passed ? "相机连拍缓冲清空极快，可流畅连拍 48MP ProRAW。" : "多文件连续落盘较慢，连拍后需要等待缓存清空。",
            durationSeconds: elapsed
        )
    }

    // 3. Game Asset Cold Load (mix of asset bundles + shader small files)
    private static func runGameLoadScenario(workDir: URL, safeAvail: Int64, token: CancellationToken) throws -> ScenarioItemResult {
        let gameDir = workDir.appendingPathComponent("fg_sc_game", isDirectory: true)
        try FileManager.default.createDirectory(at: gameDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: gameDir) }

        let bundleCount = safeAvail > 512 * 1_048_576 ? 32 : 16
        let bundleBytes = 4 * 1_048_576
        let shaderCount = 100
        let shaderBytes = 16 * 1024

        var filePaths: [(path: String, size: Int)] = []
        for i in 0..<bundleCount {
            let p = gameDir.appendingPathComponent("pak_\(i).bin").path
            try POSIXFileIO.preallocateOrWriteFile(path: p, byteCount: Int64(bundleBytes), chunkSize: 1_048_576, noCache: true, syncOnFinish: .fsyncEnd, seed: UInt64(i + 1))
            filePaths.append((p, bundleBytes))
        }
        for i in 0..<shaderCount {
            let p = gameDir.appendingPathComponent("shd_\(i).bin").path
            try POSIXFileIO.preallocateOrWriteFile(path: p, byteCount: Int64(shaderBytes), chunkSize: shaderBytes, noCache: true, syncOnFinish: .none, seed: UInt64(i + 500))
            filePaths.append((p, shaderBytes))
        }

        let readBuf = AlignedBuffer(byteCount: 1_048_576)
        var totalRead: Int64 = 0
        let t0 = POSIXFileIO.monotonicNanoseconds()
        for item in filePaths {
            if token.isCancelled || Task.isCancelled { throw POSIXIOError.cancelled }
            let fd = try POSIXFileIO.openFile(path: item.path, flags: O_RDONLY, noCache: true, disableReadAhead: true)
            defer { POSIXFileIO.closeFile(fd) }
            while true {
                let n = try POSIXFileIO.readAll(fd: fd, buffer: readBuf.rawPointer, count: 1_048_576)
                if n <= 0 { break }
                totalRead += Int64(n)
            }
        }
        let elapsed = max(0.01, Double(POSIXFileIO.monotonicNanoseconds() - t0) / 1_000_000_000.0)
        let mbps = (Double(totalRead) / 1_048_576.0) / elapsed
        let est2GBSeconds = 2048.0 / max(mbps, 1.0)
        let passed = mbps >= 150.0
        let score = min(100, max(15, Int(round(min(mbps / 1000.0, 1.0) * 100.0))))

        return ScenarioItemResult(
            kind: .gameAssetLoad,
            title: ScenarioKind.gameAssetLoad.title,
            primaryMetricLabel: "2GB 关卡冷加载预估",
            primaryMetricValue: String(format: "%.1f 秒", est2GBSeconds),
            secondaryDetails: [
                String(format: "综合资源冷读速率：%.0f MB/s", mbps),
                String(format: "混合读取 %d 个资产包 + %d 个着色器", bundleCount, shaderCount)
            ],
            score: score,
            passed: passed,
            verdict: passed ? "大型 3D 场景与纹理流式加载响应迅速。" : "资源冷加载偏慢，进入大型游戏开放世界地图等待较久。",
            durationSeconds: elapsed
        )
    }

    // 4. Photo Library / WeChat Small Files Metadata Burst
    private static func runSmallFilesScenario(workDir: URL, token: CancellationToken) throws -> ScenarioItemResult {
        let baseDir = workDir.appendingPathComponent("fg_sc_small", isDirectory: true)
        try FileManager.default.createDirectory(at: baseDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: baseDir) }

        let folderCount = 6
        let filesPerFolder = 50
        let totalFiles = folderCount * filesPerFolder
        let fileSize = 64 * 1024
        let buf = AlignedBuffer(byteCount: fileSize)
        buf.fillHighEntropy(seed: 0x7788_99AA)

        var paths: [String] = []
        paths.reserveCapacity(totalFiles)

        let t0 = POSIXFileIO.monotonicNanoseconds()
        for f in 0..<folderCount {
            let sub = baseDir.appendingPathComponent("dir_\(f)", isDirectory: true)
            try FileManager.default.createDirectory(at: sub, withIntermediateDirectories: true)
            for idx in 0..<filesPerFolder {
                if token.isCancelled || Task.isCancelled { throw POSIXIOError.cancelled }
                let p = sub.appendingPathComponent("img_\(idx).dat").path
                paths.append(p)
                let fd = try POSIXFileIO.openFile(path: p, flags: O_CREAT | O_WRONLY | O_TRUNC, noCache: true, disableReadAhead: true)
                buf.stampPageSalts(baseCounter: UInt64(paths.count))
                try POSIXFileIO.writeAll(fd: fd, buffer: buf.rawPointer, count: fileSize)
                POSIXFileIO.closeFile(fd)
            }
        }

        // Cold read all 300 small files
        for p in paths {
            if token.isCancelled || Task.isCancelled { throw POSIXIOError.cancelled }
            let fd = try POSIXFileIO.openFile(path: p, flags: O_RDONLY, noCache: true, disableReadAhead: true)
            _ = try POSIXFileIO.readAll(fd: fd, buffer: buf.rawPointer, count: fileSize)
            POSIXFileIO.closeFile(fd)
        }

        // Delete all 300 files
        for p in paths {
            try? FileManager.default.removeItem(atPath: p)
        }

        let elapsed = max(0.01, Double(POSIXFileIO.monotonicNanoseconds() - t0) / 1_000_000_000.0)
        let filesPerSec = Double(totalFiles) / elapsed
        let avgCycleMs = (elapsed * 1000.0) / Double(totalFiles)
        let passed = filesPerSec >= 120.0
        let score = min(100, max(15, Int(round(min(filesPerSec / 650.0, 1.0) * 100.0))))

        return ScenarioItemResult(
            kind: .photoLibrarySmallFiles,
            title: ScenarioKind.photoLibrarySmallFiles.title,
            primaryMetricLabel: "小文件全周期吞吐",
            primaryMetricValue: String(format: "%.0f 个/秒", filesPerSec),
            secondaryDetails: [
                String(format: "单文件创建+冷读+删除均值：%.2f ms", avgCycleMs),
                String(format: "完成 %d 个 64KB 缩略图/消息文件用时 %.2f s", totalFiles, elapsed)
            ],
            score: score,
            passed: passed,
            verdict: passed ? "目录元数据与海量碎片文件检索/清理流畅。" : "小文件创建与元数据调度耗时较高，微信/相册大批量同步偏慢。",
            durationSeconds: elapsed
        )
    }

    // 5. Large File Same-Volume Copy
    private static func runLargeCopyScenario(workDir: URL, safeAvail: Int64, token: CancellationToken) throws -> ScenarioItemResult {
        let srcPath = workDir.appendingPathComponent("fg_sc_copy_src.tmp").path
        let dstPath = workDir.appendingPathComponent("fg_sc_copy_dst.tmp").path
        defer {
            try? FileManager.default.removeItem(atPath: srcPath)
            try? FileManager.default.removeItem(atPath: dstPath)
        }

        let copyBytes = min(256 * 1_048_576, max(64 * 1_048_576, safeAvail / 4))
        try POSIXFileIO.preallocateOrWriteFile(
            path: srcPath,
            byteCount: copyBytes,
            chunkSize: 2 * 1_048_576,
            noCache: true,
            syncOnFinish: .fsyncEnd,
            seed: 0xCCDD_EEFF
        )

        let bufSize = 4 * 1_048_576
        let buf = AlignedBuffer(byteCount: bufSize)
        let srcFD = try POSIXFileIO.openFile(path: srcPath, flags: O_RDONLY, noCache: true, disableReadAhead: true)
        defer { POSIXFileIO.closeFile(srcFD) }
        let dstFD = try POSIXFileIO.openFile(path: dstPath, flags: O_CREAT | O_WRONLY | O_TRUNC, noCache: true, disableReadAhead: true)
        defer { POSIXFileIO.closeFile(dstFD) }

        let t0 = POSIXFileIO.monotonicNanoseconds()
        var copied: Int64 = 0
        while true {
            if token.isCancelled || Task.isCancelled { throw POSIXIOError.cancelled }
            let n = try POSIXFileIO.readAll(fd: srcFD, buffer: buf.rawPointer, count: bufSize)
            if n <= 0 { break }
            try POSIXFileIO.writeAll(fd: dstFD, buffer: buf.rawPointer, count: n)
            copied += Int64(n)
        }
        try POSIXFileIO.syncFile(fd: dstFD, policy: .fsyncEnd)
        let elapsed = max(0.01, Double(POSIXFileIO.monotonicNanoseconds() - t0) / 1_000_000_000.0)

        let copyMBps = (Double(copied) / 1_048_576.0) / elapsed
        let est10GBSec = (10.0 * 1024.0) / max(copyMBps, 1.0)
        let est50GBMin = (50.0 * 1024.0) / max(copyMBps, 1.0) / 60.0
        let passed = copyMBps >= 120.0
        let score = min(100, max(15, Int(round(min(copyMBps / 650.0, 1.0) * 100.0))))

        return ScenarioItemResult(
            kind: .largeFileCopy,
            title: ScenarioKind.largeFileCopy.title,
            primaryMetricLabel: "实测同盘复制速度",
            primaryMetricValue: String(format: "%.0f MB/s", copyMBps),
            secondaryDetails: [
                String(format: "预计传输 10 GB 视频耗时：%.1f 秒", est10GBSec),
                String(format: "预计备份 50 GB 素材耗时：%.1f 分钟", est50GBMin)
            ],
            score: score,
            passed: passed,
            verdict: passed ? "大文件剪辑导出与迁移效率很高。" : "大文件持续复制吞吐较低，50 GB 以上备份需预留较长时间。",
            durationSeconds: elapsed
        )
    }
}
