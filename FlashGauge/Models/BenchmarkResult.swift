import Foundation

enum StabilityRating: String, Codable, Sendable {
    case excellent
    case good
    case moderate
    case unstable

    var label: String {
        switch self {
        case .excellent: return "极稳"
        case .good: return "稳定"
        case .moderate: return "波动较大"
        case .unstable: return "极不稳定"
        }
    }

    var description: String {
        switch self {
        case .excellent: return "变异系数 CV < 5%，多次测量高度一致"
        case .good: return "变异系数 CV 5–12%，属于正常硬件与系统波动"
        case .moderate: return "变异系数 CV 12–25%，可能受热节流或缓存影响"
        case .unstable: return "变异系数 CV ≥ 25%，存在显著降速或缓存跌落"
        }
    }
}

struct StatisticsSummary: Codable, Equatable, Sendable {
    let samples: [Double]
    let median: Double
    let mean: Double
    let min: Double
    let max: Double
    let stdDev: Double
    let cvPercent: Double
    let iqr: Double
    let stability: StabilityRating
}

struct LatencyStats: Codable, Equatable, Sendable {
    let avgUs: Double
    let p50Us: Double
    let p95Us: Double
    let p99Us: Double
    let maxUs: Double
}

struct Random4KMetric: Codable, Equatable, Sendable {
    let queueDepth: Int
    let iops: StatisticsSummary
    let mbps: StatisticsSummary
    let latency: LatencyStats
}

struct SpeedSample: Codable, Identifiable, Equatable, Sendable {
    let id: UUID
    let elapsedSeconds: Double
    let writtenGB: Double
    let instantMBps: Double
    let rollingAvgMBps: Double
    let thermalLevel: Int
    let latencyMs: Double

    init(
        id: UUID = UUID(),
        elapsedSeconds: Double,
        writtenGB: Double,
        instantMBps: Double,
        rollingAvgMBps: Double,
        thermalLevel: Int = 0,
        latencyMs: Double = 0
    ) {
        self.id = id
        self.elapsedSeconds = elapsedSeconds
        self.writtenGB = writtenGB
        self.instantMBps = instantMBps
        self.rollingAvgMBps = rollingAvgMBps
        self.thermalLevel = thermalLevel
        self.latencyMs = latencyMs
    }
}

struct BenchmarkRunResult: Codable, Identifiable, Equatable, Sendable {
    let id: UUID
    let config: BenchmarkConfig
    let seqWrite: StatisticsSummary?
    let seqRead: StatisticsSummary?
    let mixed: StatisticsSummary?
    let random4KWriteQ1: Random4KMetric?
    let random4KReadQ1: Random4KMetric?
    let random4KWriteHighQD: Random4KMetric?
    let random4KReadHighQD: Random4KMetric?
    let timelineSamples: [SpeedSample]
    let initialThermalLevel: Int
    let peakThermalLevel: Int
    let stabilityDiagnosis: String
    let totalDurationSeconds: Double

    init(
        id: UUID = UUID(),
        config: BenchmarkConfig,
        seqWrite: StatisticsSummary? = nil,
        seqRead: StatisticsSummary? = nil,
        mixed: StatisticsSummary? = nil,
        random4KWriteQ1: Random4KMetric? = nil,
        random4KReadQ1: Random4KMetric? = nil,
        random4KWriteHighQD: Random4KMetric? = nil,
        random4KReadHighQD: Random4KMetric? = nil,
        timelineSamples: [SpeedSample] = [],
        initialThermalLevel: Int = 0,
        peakThermalLevel: Int = 0,
        stabilityDiagnosis: String = "",
        totalDurationSeconds: Double = 0
    ) {
        self.id = id
        self.config = config
        self.seqWrite = seqWrite
        self.seqRead = seqRead
        self.mixed = mixed
        self.random4KWriteQ1 = random4KWriteQ1
        self.random4KReadQ1 = random4KReadQ1
        self.random4KWriteHighQD = random4KWriteHighQD
        self.random4KReadHighQD = random4KReadHighQD
        self.timelineSamples = timelineSamples
        self.initialThermalLevel = initialThermalLevel
        self.peakThermalLevel = peakThermalLevel
        self.stabilityDiagnosis = stabilityDiagnosis
        self.totalDurationSeconds = totalDurationSeconds
    }
}
