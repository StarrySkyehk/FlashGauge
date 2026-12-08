package com.starryskyehk.flashgauge.model

import kotlinx.serialization.Serializable

@Serializable
data class VolumeMetadata(
    val name: String,
    val fileSystemType: String,
    val totalBytes: Long,
    val availableBytes: Long,
    val usedBytes: Long,
    val occupancyPercent: Double,
    val isInternal: Boolean,
    val isRemovable: Boolean,
    val isReadOnly: Boolean,
    val maxFileSizeBytes: Long? = null,
    val volumeUUID: String? = null
) {
    val totalGB: Double get() = totalBytes / 1_000_000_000.0
    val availableGB: Double get() = availableBytes / 1_000_000_000.0
    val usedGB: Double get() = usedBytes / 1_000_000_000.0

    val isFAT32Limited: Boolean
        get() {
            val lower = fileSystemType.lowercase()
            if (lower.contains("vfat") || lower.contains("msdos") || lower.contains("fat32")) {
                return true
            }
            val max = maxFileSizeBytes
            return max != null && max > 0 && max <= 4_294_967_296L
        }
}

@Serializable
data class StorageTarget(
    val id: String,
    val displayName: String,
    val isExternal: Boolean,
    val treeUriString: String? = null,
    val localPath: String? = null,
    val metadata: VolumeMetadata
) {
    companion object {
        fun makeExternalId(name: String, totalBytes: Long, uuid: String?): String {
            if (!uuid.isNullOrBlank()) return "ext:$uuid"
            val sanitized = name.replace(" ", "_")
            return "ext:$sanitized:$totalBytes"
        }
    }
}

@Serializable
enum class HostUSBPortSpec(val displayName: String, val theoreticalMaxMBps: Double) {
    USB2_OTG("USB-C / Micro-USB (USB 2.0 / 480 Mbps)", 45.0),
    USB3_GEN1("USB-C (USB 3.2 Gen 1 / 5 Gbps)", 480.0),
    USB3_GEN2("USB-C (USB 3.2 Gen 2 / 10 Gbps)", 1050.0),
    USB4_GEN2X2("USB-C (USB 3.2 Gen 2x2 / USB4 / 20–40 Gbps)", 2400.0),
    UNKNOWN("USB-C / OTG (未知控制器协商速率)", 1050.0);

    val isUSB2Limited: Boolean get() = this == USB2_OTG
}
