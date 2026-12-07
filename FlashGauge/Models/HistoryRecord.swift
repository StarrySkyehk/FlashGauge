import Foundation

struct DeviceSnapshot: Codable, Equatable, Sendable {
    let modelIdentifier: String
    let modelName: String
    let hostPortSpec: HostUSBPortSpec
    let iosVersion: String
    let totalCapacityBytes: Int64
    let availableCapacityBytes: Int64
    let occupancyPercent: Double
    let batteryLevel: Float
    let thermalLevel: Int
}

enum RecordPayload: Codable, Equatable, Sendable {
    case benchmark(BenchmarkRunResult)
    case stress(StressTestResult)
    case occupancy(OccupancyTestResult)
    case diagnostics(ConnectionDiagnosisResult)
    case scenarios(ScenarioSuiteResult)

    var categoryTitle: String {
        switch self {
        case .benchmark: return "基准测速"
        case .stress: return "压力 & SLC/颗粒"
        case .occupancy: return "满盘衰减模拟"
        case .diagnostics: return "外设连接诊断"
        case .scenarios: return "真实场景测试"
        }
    }

    var systemImage: String {
        switch self {
        case .benchmark: return "gauge.with.dots.needle.67percent"
        case .stress: return "flame.fill"
        case .occupancy: return "chart.line.downtrend.xyaxis"
        case .diagnostics: return "cable.connector"
        case .scenarios: return "play.rectangle.on.rectangle.fill"
        }
    }
}

struct HistoryRecord: Codable, Identifiable, Equatable, Sendable {
    let id: UUID
    let timestamp: Date
    let targetId: String
    let targetName: String
    let isExternal: Bool
    let fileSystemType: String
    let deviceSnapshot: DeviceSnapshot
    let payload: RecordPayload

    init(
        id: UUID = UUID(),
        timestamp: Date = Date(),
        targetId: String,
        targetName: String,
        isExternal: Bool,
        fileSystemType: String,
        deviceSnapshot: DeviceSnapshot,
        payload: RecordPayload
    ) {
        self.id = id
        self.timestamp = timestamp
        self.targetId = targetId
        self.targetName = targetName
        self.isExternal = isExternal
        self.fileSystemType = fileSystemType
        self.deviceSnapshot = deviceSnapshot
        self.payload = payload
    }
}

struct ReferenceBaseline: Identifiable, Sendable {
    let id: String
    let name: String
    let seqReadMBps: Double
    let seqWriteMBps: Double
    let random4KReadIOPS: Double
    let notes: String

    static let builtInTiers: [ReferenceBaseline] = [
        ReferenceBaseline(
            id: "iphone_pro_nvme",
            name: "iPhone Pro 内置 NVMe",
            seqReadMBps: 2400,
            seqWriteMBps: 1850,
            random4KReadIOPS: 42000,
            notes: "Apple 自研 NVMe 控制器参考线"
        ),
        ReferenceBaseline(
            id: "usb3_gen2_ssd",
            name: "USB 3.2 Gen 2 外置 SSD (10Gbps)",
            seqReadMBps: 980,
            seqWriteMBps: 900,
            random4KReadIOPS: 18000,
            notes: "支持 ProRes 4K60/4K120 外录"
        ),
        ReferenceBaseline(
            id: "usb3_gen1_ssd",
            name: "USB 3.2 Gen 1 外置盘 (5Gbps)",
            seqReadMBps: 450,
            seqWriteMBps: 400,
            random4KReadIOPS: 9000,
            notes: "支持 ProRes 4K30/4K60 基础外录"
        ),
        ReferenceBaseline(
            id: "uhs1_sd",
            name: "UHS-I SD/TF 卡",
            seqReadMBps: 95,
            seqWriteMBps: 75,
            random4KReadIOPS: 1800,
            notes: "适合照片与常规 4K H.265 视频"
        ),
        ReferenceBaseline(
            id: "usb2_drive",
            name: "USB 2.0 慢速盘/线缆瓶颈",
            seqReadMBps: 38,
            seqWriteMBps: 28,
            random4KReadIOPS: 450,
            notes: "受限于 480 Mbps 总线带宽"
        )
    ]
}
