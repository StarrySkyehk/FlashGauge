import Foundation

struct SLCCacheAnalysis: Codable, Equatable, Sendable {
    let exhaustionDetected: Bool
    let exhaustionPointGB: Double?
    let slcSpeedMBps: Double
    let postCacheSpeedMBps: Double
    let dropPercent: Double
    let secondaryCliffGB: Double?
    let secondaryPostSpeedMBps: Double?
    let varianceReduction: Double
    let thermalConfounderDetected: Bool
    let summary: String
    let recommendation: String
}

enum InferredNANDType: String, Codable, Sendable {
    case highEndTLC
    case mainstreamTLC
    case qlc
    case entryFlash
    case interfaceLimited
    case inconclusive

    var displayName: String {
        switch self {
        case .highEndTLC: return "高规格 TLC / 独立缓存方案"
        case .mainstreamTLC: return "主流 TLC 颗粒"
        case .qlc: return "疑似 QLC 颗粒"
        case .entryFlash: return "入门级闪存 / U盘或存储卡"
        case .interfaceLimited: return "接口/总线瓶颈受限"
        case .inconclusive: return "数据不足，需延长持续写入"
        }
    }

    var shortBadge: String {
        switch self {
        case .highEndTLC: return "旗舰 TLC"
        case .mainstreamTLC: return "主流 TLC"
        case .qlc: return "疑似 QLC"
        case .entryFlash: return "入门闪存"
        case .interfaceLimited: return "接口受限"
        case .inconclusive: return "待深入测试"
        }
    }
}

struct EvidenceFactor: Codable, Identifiable, Equatable, Sendable {
    let id: UUID
    let title: String
    let measuredValue: String
    let interpretation: String
    let weightLabel: String

    init(
        id: UUID = UUID(),
        title: String,
        measuredValue: String,
        interpretation: String,
        weightLabel: String
    ) {
        self.id = id
        self.title = title
        self.measuredValue = measuredValue
        self.interpretation = interpretation
        self.weightLabel = weightLabel
    }
}

struct ProResReadiness: Codable, Equatable, Sendable {
    let supports4K30: Bool
    let supports4K60: Bool
    let supports4K120: Bool
    let bottleneckNote: String
}

struct NANDInferenceReport: Codable, Equatable, Sendable {
    let inferredType: InferredNANDType
    let confidencePercent: Int
    let evidence: [EvidenceFactor]
    let lifespanAdvice: String
    let recommendedFreeSpacePercent: Int
    let proResReadiness: ProResReadiness
    let disclaimer: String
}

struct StressTestResult: Codable, Identifiable, Equatable, Sendable {
    let id: UUID
    let config: StressConfig
    let samples: [SpeedSample]
    let totalWrittenGB: Double
    let durationSeconds: Double
    let peakMBps: Double
    let averageMBps: Double
    let minMBps: Double
    let peakThermalLevel: Int
    let stoppedForThermal: Bool
    let slcAnalysis: SLCCacheAnalysis
    let nandReport: NANDInferenceReport

    init(
        id: UUID = UUID(),
        config: StressConfig,
        samples: [SpeedSample],
        totalWrittenGB: Double,
        durationSeconds: Double,
        peakMBps: Double,
        averageMBps: Double,
        minMBps: Double,
        peakThermalLevel: Int,
        stoppedForThermal: Bool,
        slcAnalysis: SLCCacheAnalysis,
        nandReport: NANDInferenceReport
    ) {
        self.id = id
        self.config = config
        self.samples = samples
        self.totalWrittenGB = totalWrittenGB
        self.durationSeconds = durationSeconds
        self.peakMBps = peakMBps
        self.averageMBps = averageMBps
        self.minMBps = minMBps
        self.peakThermalLevel = peakThermalLevel
        self.stoppedForThermal = stoppedForThermal
        self.slcAnalysis = slcAnalysis
        self.nandReport = nandReport
    }
}

struct OccupancyPoint: Codable, Identifiable, Equatable, Sendable {
    let id: UUID
    let targetOccupancyPercent: Double
    let actualOccupancyPercent: Double
    let seqWriteMBps: Double
    let seqReadMBps: Double
    let rand4KWriteIOPS: Double
    let rand4KReadIOPS: Double
    let isBaseline: Bool

    init(
        id: UUID = UUID(),
        targetOccupancyPercent: Double,
        actualOccupancyPercent: Double,
        seqWriteMBps: Double,
        seqReadMBps: Double,
        rand4KWriteIOPS: Double,
        rand4KReadIOPS: Double,
        isBaseline: Bool
    ) {
        self.id = id
        self.targetOccupancyPercent = targetOccupancyPercent
        self.actualOccupancyPercent = actualOccupancyPercent
        self.seqWriteMBps = seqWriteMBps
        self.seqReadMBps = seqReadMBps
        self.rand4KWriteIOPS = rand4KWriteIOPS
        self.rand4KReadIOPS = rand4KReadIOPS
        self.isBaseline = isBaseline
    }
}

struct OccupancyTestResult: Codable, Identifiable, Equatable, Sendable {
    let id: UUID
    let points: [OccupancyPoint]
    let degradationKneePercent: Double?
    let seqWriteDropPercent: Double
    let rand4KWriteDropPercent: Double
    let summary: String
    let recommendation: String

    init(
        id: UUID = UUID(),
        points: [OccupancyPoint],
        degradationKneePercent: Double?,
        seqWriteDropPercent: Double,
        rand4KWriteDropPercent: Double,
        summary: String,
        recommendation: String
    ) {
        self.id = id
        self.points = points
        self.degradationKneePercent = degradationKneePercent
        self.seqWriteDropPercent = seqWriteDropPercent
        self.rand4KWriteDropPercent = rand4KWriteDropPercent
        self.summary = summary
        self.recommendation = recommendation
    }
}

enum LinkSpeedTier: String, Codable, Sendable {
    case usb2
    case uhs1OrLimited
    case usb3Gen1
    case usb3Gen2
    case usb4Thunderbolt

    var displayName: String {
        switch self {
        case .usb2: return "USB 2.0 (480 Mbps)"
        case .uhs1OrLimited: return "UHS-I / 受限 USB 3.0"
        case .usb3Gen1: return "USB 3.2 Gen 1 (5 Gbps)"
        case .usb3Gen2: return "USB 3.2 Gen 2 (10 Gbps)"
        case .usb4Thunderbolt: return "USB 3.2 Gen 2x2 / USB4 / Thunderbolt (20–40 Gbps)"
        }
    }

    var shortName: String {
        switch self {
        case .usb2: return "USB 2.0"
        case .uhs1OrLimited: return "UHS-I/受限"
        case .usb3Gen1: return "5 Gbps"
        case .usb3Gen2: return "10 Gbps"
        case .usb4Thunderbolt: return "20-40 Gbps"
        }
    }
}

struct ConnectionDiagnosisResult: Codable, Identifiable, Equatable, Sendable {
    let id: UUID
    let volumeMetadata: VolumeMetadata
    let hostPortSpec: HostUSBPortSpec
    let estimatedTier: LinkSpeedTier
    let peakSeqReadMBps: Double
    let peakSeqWriteMBps: Double
    let burstLatencyAvgMs: Double
    let burstLatencyP99Ms: Double
    let stutterCount: Int
    let jitterCVPercent: Double
    let burstSamples: [SpeedSample]
    let cableBottleneckSuspected: Bool
    let hostPortBottleneck: Bool
    let fileSystemAudit: [String]
    let proResReadiness: ProResReadiness
    let healthScore: Int
    let verdict: String
    let recommendations: [String]

    init(
        id: UUID = UUID(),
        volumeMetadata: VolumeMetadata,
        hostPortSpec: HostUSBPortSpec,
        estimatedTier: LinkSpeedTier,
        peakSeqReadMBps: Double,
        peakSeqWriteMBps: Double,
        burstLatencyAvgMs: Double,
        burstLatencyP99Ms: Double,
        stutterCount: Int,
        jitterCVPercent: Double,
        burstSamples: [SpeedSample],
        cableBottleneckSuspected: Bool,
        hostPortBottleneck: Bool,
        fileSystemAudit: [String],
        proResReadiness: ProResReadiness,
        healthScore: Int,
        verdict: String,
        recommendations: [String]
    ) {
        self.id = id
        self.volumeMetadata = volumeMetadata
        self.hostPortSpec = hostPortSpec
        self.estimatedTier = estimatedTier
        self.peakSeqReadMBps = peakSeqReadMBps
        self.peakSeqWriteMBps = peakSeqWriteMBps
        self.burstLatencyAvgMs = burstLatencyAvgMs
        self.burstLatencyP99Ms = burstLatencyP99Ms
        self.stutterCount = stutterCount
        self.jitterCVPercent = jitterCVPercent
        self.burstSamples = burstSamples
        self.cableBottleneckSuspected = cableBottleneckSuspected
        self.hostPortBottleneck = hostPortBottleneck
        self.fileSystemAudit = fileSystemAudit
        self.proResReadiness = proResReadiness
        self.healthScore = healthScore
        self.verdict = verdict
        self.recommendations = recommendations
    }
}

enum ScenarioKind: String, Codable, CaseIterable, Identifiable, Sendable {
    case proRes4K60
    case rawPhotoBurst
    case gameAssetLoad
    case photoLibrarySmallFiles
    case largeFileCopy

    var id: String { rawValue }

    var title: String {
        switch self {
        case .proRes4K60: return "ProRes 4K60 视频录制流"
        case .rawPhotoBurst: return "RAW 相机连拍突发写入"
        case .gameAssetLoad: return "大型游戏资源冷加载"
        case .photoLibrarySmallFiles: return "相册/微信小文件高频读写"
        case .largeFileCopy: return "大文件导出与备份复制"
        }
    }

    var subtitle: String {
        switch self {
        case .proRes4K60: return "模拟 ≥220 MB/s 持续视频码流，监测逐秒掉帧风险"
        case .rawPhotoBurst: return "连续写入 24 帧 32 MB RAW 图像并强制刷盘"
        case .gameAssetLoad: return "混合大包与着色器小文件冷读取，换算 2GB 关卡加载耗时"
        case .photoLibrarySmallFiles: return "在多级目录中创建、冷读、删除 300 个小文件"
        case .largeFileCopy: return "同卷冷读+写入+刷盘，估算 10GB/50GB 拷贝时间"
        }
    }

    var systemImage: String {
        switch self {
        case .proRes4K60: return "video.fill"
        case .rawPhotoBurst: return "camera.aperture"
        case .gameAssetLoad: return "gamecontroller.fill"
        case .photoLibrarySmallFiles: return "photo.on.rectangle.angled"
        case .largeFileCopy: return "doc.on.doc.fill"
        }
    }
}

struct ScenarioItemResult: Codable, Identifiable, Equatable, Sendable {
    let id: UUID
    let kind: ScenarioKind
    let title: String
    let primaryMetricLabel: String
    let primaryMetricValue: String
    let secondaryDetails: [String]
    let score: Int
    let passed: Bool
    let verdict: String
    let durationSeconds: Double

    init(
        id: UUID = UUID(),
        kind: ScenarioKind,
        title: String,
        primaryMetricLabel: String,
        primaryMetricValue: String,
        secondaryDetails: [String],
        score: Int,
        passed: Bool,
        verdict: String,
        durationSeconds: Double
    ) {
        self.id = id
        self.kind = kind
        self.title = title
        self.primaryMetricLabel = primaryMetricLabel
        self.primaryMetricValue = primaryMetricValue
        self.secondaryDetails = secondaryDetails
        self.score = score
        self.passed = passed
        self.verdict = verdict
        self.durationSeconds = durationSeconds
    }
}

struct ScenarioSuiteResult: Codable, Identifiable, Equatable, Sendable {
    let id: UUID
    let items: [ScenarioItemResult]
    let overallScore: Int
    let overallVerdict: String
    let totalDurationSeconds: Double

    init(
        id: UUID = UUID(),
        items: [ScenarioItemResult],
        overallScore: Int,
        overallVerdict: String,
        totalDurationSeconds: Double
    ) {
        self.id = id
        self.items = items
        self.overallScore = overallScore
        self.overallVerdict = overallVerdict
        self.totalDurationSeconds = totalDurationSeconds
    }
}
