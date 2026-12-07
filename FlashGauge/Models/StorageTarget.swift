import Foundation

struct VolumeMetadata: Codable, Equatable, Sendable {
    let name: String
    let fileSystemType: String
    let totalBytes: Int64
    let availableBytes: Int64
    let usedBytes: Int64
    let occupancyPercent: Double
    let isInternal: Bool
    let isRemovable: Bool
    let isReadOnly: Bool
    let maxFileSizeBytes: Int64?
    let volumeUUID: String?

    var totalGB: Double { Double(totalBytes) / 1_000_000_000.0 }
    var availableGB: Double { Double(availableBytes) / 1_000_000_000.0 }
    var usedGB: Double { Double(usedBytes) / 1_000_000_000.0 }

    var isFAT32Limited: Bool {
        let lower = fileSystemType.lowercased()
        if lower.contains("msdos") || lower.contains("fat32") {
            return true
        }
        if let maxFile = maxFileSizeBytes, maxFile > 0 && maxFile <= 4_294_967_296 {
            return true
        }
        return false
    }
}

struct StorageTarget: Codable, Identifiable, Equatable, Sendable {
    let id: String
    var displayName: String
    let isExternal: Bool
    var bookmarkData: Data?
    var metadata: VolumeMetadata

    static func makeExternalID(name: String, totalBytes: Int64, volumeUUID: String?) -> String {
        if let uuid = volumeUUID, !uuid.isEmpty {
            return "ext:\(uuid)"
        }
        let sanitized = name.replacingOccurrences(of: " ", with: "_")
        return "ext:\(sanitized):\(totalBytes)"
    }
}

enum HostUSBPortSpec: String, Codable, Sendable {
    case lightningUSB2
    case usbC2
    case usbC3Gen2
    case thunderboltUSB4
    case unknown

    var displayName: String {
        switch self {
        case .lightningUSB2: return "Lightning (USB 2.0 / 480 Mbps)"
        case .usbC2: return "USB-C (USB 2.0 / 480 Mbps)"
        case .usbC3Gen2: return "USB-C (USB 3.2 Gen 2 / 10 Gbps)"
        case .thunderboltUSB4: return "USB-C (Thunderbolt / USB4 / 40 Gbps)"
        case .unknown: return "未知接口"
        }
    }

    var theoreticalMaxMBps: Double {
        switch self {
        case .lightningUSB2, .usbC2: return 45.0
        case .usbC3Gen2: return 1050.0
        case .thunderboltUSB4: return 3200.0
        case .unknown: return 1050.0
        }
    }

    var isUSB2Limited: Bool {
        self == .lightningUSB2 || self == .usbC2
    }
}
