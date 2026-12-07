import Foundation
import UIKit

enum DeviceInfoService {
    static func modelIdentifier() -> String {
        var systemInfo = utsname()
        uname(&systemInfo)
        let machineMirror = Mirror(reflecting: systemInfo.machine)
        let identifier = machineMirror.children.reduce("") { identifier, element in
            guard let value = element.value as? Int8, value != 0 else { return identifier }
            return identifier + String(UnicodeScalar(UInt8(value)))
        }
        return identifier
    }

    static func friendlyDeviceName(identifier: String = modelIdentifier()) -> String {
        if identifier == "x86_64" || identifier == "arm64" {
            let simName = ProcessInfo.processInfo.environment["SIMULATOR_DEVICE_NAME"] ?? "iOS Simulator"
            return "\(simName) (模拟器)"
        }
        let map: [String: String] = [
            // iPhone 17 / 16 / 15 / 14 / 13 / 12 / 11
            "iPhone18,1": "iPhone 17 Pro",
            "iPhone18,2": "iPhone 17 Pro Max",
            "iPhone18,3": "iPhone 17",
            "iPhone18,4": "iPhone 17 Air",
            "iPhone17,1": "iPhone 16 Pro",
            "iPhone17,2": "iPhone 16 Pro Max",
            "iPhone17,3": "iPhone 16",
            "iPhone17,4": "iPhone 16 Plus",
            "iPhone17,5": "iPhone 16e",
            "iPhone16,1": "iPhone 15 Pro",
            "iPhone16,2": "iPhone 15 Pro Max",
            "iPhone15,4": "iPhone 15",
            "iPhone15,5": "iPhone 15 Plus",
            "iPhone15,2": "iPhone 14 Pro",
            "iPhone15,3": "iPhone 14 Pro Max",
            "iPhone14,7": "iPhone 14",
            "iPhone14,8": "iPhone 14 Plus",
            "iPhone14,2": "iPhone 13 Pro",
            "iPhone14,3": "iPhone 13 Pro Max",
            "iPhone14,4": "iPhone 13 mini",
            "iPhone14,5": "iPhone 13",
            "iPhone14,6": "iPhone SE (3rd gen)",
            "iPhone13,1": "iPhone 12 mini",
            "iPhone13,2": "iPhone 12",
            "iPhone13,3": "iPhone 12 Pro",
            "iPhone13,4": "iPhone 12 Pro Max",
            "iPhone12,1": "iPhone 11",
            "iPhone12,3": "iPhone 11 Pro",
            "iPhone12,5": "iPhone 11 Pro Max",
            // iPad Pro / Air / mini
            "iPad16,3": "iPad Pro 11\" (M4)",
            "iPad16,4": "iPad Pro 11\" (M4)",
            "iPad16,5": "iPad Pro 13\" (M4)",
            "iPad16,6": "iPad Pro 13\" (M4)",
            "iPad14,3": "iPad Pro 11\" (M2)",
            "iPad14,4": "iPad Pro 11\" (M2)",
            "iPad14,5": "iPad Pro 12.9\" (M2)",
            "iPad14,6": "iPad Pro 12.9\" (M2)",
            "iPad13,4": "iPad Pro 11\" (M1)",
            "iPad13,5": "iPad Pro 11\" (M1)",
            "iPad13,8": "iPad Pro 12.9\" (M1)",
            "iPad13,9": "iPad Pro 12.9\" (M1)",
            "iPad14,8": "iPad Air 11\" (M2)",
            "iPad14,9": "iPad Air 11\" (M2)",
            "iPad14,10": "iPad Air 13\" (M2)",
            "iPad14,11": "iPad Air 13\" (M2)",
            "iPad13,16": "iPad Air (M1)",
            "iPad13,17": "iPad Air (M1)",
            "iPad14,1": "iPad mini (6th gen)",
            "iPad14,2": "iPad mini (6th gen)",
            "iPad16,1": "iPad mini (A17 Pro)",
            "iPad16,2": "iPad mini (A17 Pro)"
        ]
        return map[identifier] ?? identifier
    }

    static func hostUSBPortSpec(identifier: String = modelIdentifier()) -> HostUSBPortSpec {
        let usb3ProPhones: Set<String> = [
            "iPhone16,1", "iPhone16,2",
            "iPhone17,1", "iPhone17,2",
            "iPhone18,1", "iPhone18,2"
        ]
        let usb2USBCPhones: Set<String> = [
            "iPhone15,4", "iPhone15,5",
            "iPhone17,3", "iPhone17,4", "iPhone17,5",
            "iPhone18,3", "iPhone18,4"
        ]
        let thunderboltIPads: Set<String> = [
            "iPad13,4", "iPad13,5", "iPad13,6", "iPad13,7",
            "iPad13,8", "iPad13,9", "iPad13,10", "iPad13,11",
            "iPad14,3", "iPad14,4", "iPad14,5", "iPad14,6",
            "iPad16,3", "iPad16,4", "iPad16,5", "iPad16,6"
        ]
        let usb3Gen2IPads: Set<String> = [
            "iPad13,16", "iPad13,17",
            "iPad14,8", "iPad14,9", "iPad14,10", "iPad14,11",
            "iPad16,1", "iPad16,2"
        ]

        if usb3ProPhones.contains(identifier) || usb3Gen2IPads.contains(identifier) {
            return .usbC3Gen2
        }
        if thunderboltIPads.contains(identifier) {
            return .thunderboltUSB4
        }
        if usb2USBCPhones.contains(identifier) {
            return .usbC2
        }
        if identifier.hasPrefix("iPhone") {
            return .lightningUSB2
        }
        if identifier == "x86_64" || identifier == "arm64" {
            return .usbC3Gen2
        }
        return .unknown
    }

    static func thermalLevelLabel(_ level: Int) -> String {
        switch level {
        case 0: return "正常 (Nominal)"
        case 1: return "微温 (Fair)"
        case 2: return "发热降频风险 (Serious)"
        default: return "严重过热 (Critical)"
        }
    }

    @MainActor
    static func captureSnapshot(for metadata: VolumeMetadata) -> DeviceSnapshot {
        UIDevice.current.isBatteryMonitoringEnabled = true
        let id = modelIdentifier()
        return DeviceSnapshot(
            modelIdentifier: id,
            modelName: friendlyDeviceName(identifier: id),
            hostPortSpec: hostUSBPortSpec(identifier: id),
            iosVersion: UIDevice.current.systemVersion,
            totalCapacityBytes: metadata.totalBytes,
            availableCapacityBytes: metadata.availableBytes,
            occupancyPercent: metadata.occupancyPercent,
            batteryLevel: UIDevice.current.batteryLevel,
            thermalLevel: BenchmarkEngine.currentThermalLevel()
        )
    }
}
