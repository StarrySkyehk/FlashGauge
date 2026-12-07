import Foundation

enum BenchmarkWorkload: String, Codable, CaseIterable, Identifiable, Sendable {
    case fullSuite
    case sequentialOnly
    case random4KOnly
    case mixedIO

    var id: String { rawValue }

    var displayName: String {
        switch self {
        case .fullSuite: return "标准综合"
        case .sequentialOnly: return "仅顺序读写"
        case .random4KOnly: return "仅随机 4K"
        case .mixedIO: return "混合读写 70/30"
        }
    }

    var shortName: String {
        switch self {
        case .fullSuite: return "综合"
        case .sequentialOnly: return "顺序"
        case .random4KOnly: return "4K"
        case .mixedIO: return "混合"
        }
    }
}

enum IODirection: String, Codable, CaseIterable, Identifiable, Sendable {
    case writeAndRead
    case writeOnly
    case readOnly

    var id: String { rawValue }

    var displayName: String {
        switch self {
        case .writeAndRead: return "先写后读"
        case .writeOnly: return "仅写入"
        case .readOnly: return "仅读取"
        }
    }
}

enum SyncPolicy: String, Codable, CaseIterable, Identifiable, Sendable {
    case none
    case fsyncEnd
    case fullFsyncEnd
    case fsyncPerChunk

    var id: String { rawValue }

    var displayName: String {
        switch self {
        case .none: return "仅 F_NOCACHE"
        case .fsyncEnd: return "F_NOCACHE + fsync"
        case .fullFsyncEnd: return "F_NOCACHE + F_FULLFSYNC"
        case .fsyncPerChunk: return "每块 fsync"
        }
    }

    var shortDescription: String {
        switch self {
        case .none: return "绕过页缓存，结束不强制刷盘"
        case .fsyncEnd: return "绕过页缓存，结束调用 fsync 落盘"
        case .fullFsyncEnd: return "强落盘屏障，绕过控制器易失缓存"
        case .fsyncPerChunk: return "每次 I/O 后强刷盘（极严格）"
        }
    }
}

struct BenchmarkConfig: Codable, Equatable, Sendable {
    var workload: BenchmarkWorkload
    var direction: IODirection
    var sequentialFileSizeMB: Int
    var sequentialBlockSizeKB: Int
    var randomFileSizeMB: Int
    var randomBlockSizeBytes: Int
    var randomQueueDepth: Int
    var runHighQDComparison: Bool
    var randomDurationSeconds: Double
    var repeatCount: Int
    var warmupPass: Bool
    var cooldownSeconds: Double
    var bypassPageCache: Bool
    var syncPolicy: SyncPolicy
    var mixedReadRatio: Double

    static let sequentialFileSizePresetsMB: [Int] = [64, 128, 256, 512, 1024, 2048, 4096]
    static let sequentialBlockSizeOptionsKB: [Int] = [4, 16, 64, 128, 256, 512, 1024, 4096, 8192, 16384]
    static let randomFileSizePresetsMB: [Int] = [64, 128, 256, 512, 1024]
    static let randomQueueDepthOptions: [Int] = [1, 4, 8, 16, 32]
    static let repeatPresets: [Int] = [1, 3, 5, 6, 9, 10]
    static let cooldownOptions: [Double] = [0.0, 0.5, 2.0, 5.0]

    init(
        workload: BenchmarkWorkload = .fullSuite,
        direction: IODirection = .writeAndRead,
        sequentialFileSizeMB: Int = 512,
        sequentialBlockSizeKB: Int = 1024,
        randomFileSizeMB: Int = 256,
        randomBlockSizeBytes: Int = 4096,
        randomQueueDepth: Int = 8,
        runHighQDComparison: Bool = true,
        randomDurationSeconds: Double = 5.0,
        repeatCount: Int = 3,
        warmupPass: Bool = false,
        cooldownSeconds: Double = 0.5,
        bypassPageCache: Bool = true,
        syncPolicy: SyncPolicy = .fsyncEnd,
        mixedReadRatio: Double = 0.7
    ) {
        self.workload = workload
        self.direction = direction
        self.sequentialFileSizeMB = min(max(sequentialFileSizeMB, 16), 16384)
        self.sequentialBlockSizeKB = max(sequentialBlockSizeKB, 4)
        self.randomFileSizeMB = min(max(randomFileSizeMB, 32), 4096)
        self.randomBlockSizeBytes = max(randomBlockSizeBytes, 4096)
        self.randomQueueDepth = min(max(randomQueueDepth, 1), 32)
        self.runHighQDComparison = runHighQDComparison
        self.randomDurationSeconds = min(max(randomDurationSeconds, 2.0), 30.0)
        self.repeatCount = min(max(repeatCount, 1), 12)
        self.warmupPass = warmupPass
        self.cooldownSeconds = min(max(cooldownSeconds, 0.0), 10.0)
        self.bypassPageCache = bypassPageCache
        self.syncPolicy = syncPolicy
        self.mixedReadRatio = min(max(mixedReadRatio, 0.1), 0.9)
    }

    static var `default`: BenchmarkConfig { BenchmarkConfig() }

    var clampedForStorage: BenchmarkConfig {
        var copy = self
        copy.sequentialFileSizeMB = min(max(sequentialFileSizeMB, 16), 16384)
        copy.randomFileSizeMB = min(max(randomFileSizeMB, 32), 4096)
        copy.repeatCount = min(max(repeatCount, 1), 12)
        copy.randomDurationSeconds = min(max(randomDurationSeconds, 2.0), 30.0)
        return copy
    }
}

struct StressConfig: Codable, Equatable, Sendable {
    var targetSizeGB: Double
    var blockSizeMB: Int
    var segmentSizeMB: Int
    var rollingWindowMode: Bool
    var rollingWindowGB: Double
    var pauseOnCriticalThermal: Bool
    var syncPolicy: SyncPolicy

    static let targetPresetsGB: [Double] = [2, 5, 10, 20, 50, 100]
    static let blockSizeOptionsMB: [Int] = [1, 2, 4, 8, 16]

    init(
        targetSizeGB: Double = 10.0,
        blockSizeMB: Int = 4,
        segmentSizeMB: Int = 2048,
        rollingWindowMode: Bool = false,
        rollingWindowGB: Double = 4.0,
        pauseOnCriticalThermal: Bool = true,
        syncPolicy: SyncPolicy = .fsyncEnd
    ) {
        self.targetSizeGB = min(max(targetSizeGB, 2.0), 100.0)
        self.blockSizeMB = min(max(blockSizeMB, 1), 16)
        self.segmentSizeMB = min(max(segmentSizeMB, 256), 2048)
        self.rollingWindowMode = rollingWindowMode
        self.rollingWindowGB = min(max(rollingWindowGB, 1.0), 32.0)
        self.pauseOnCriticalThermal = pauseOnCriticalThermal
        self.syncPolicy = syncPolicy
    }

    static var `default`: StressConfig { StressConfig() }
}
