package com.starryskyehk.flashgauge.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
data class DeviceSnapshot(
    val modelIdentifier: String,
    val modelName: String,
    val hostPortSpec: HostUSBPortSpec,
    val androidVersion: String,
    val totalCapacityBytes: Long,
    val availableCapacityBytes: Long,
    val occupancyPercent: Double,
    val batteryLevel: Float,
    val batteryTempCelsius: Float,
    val thermalLevel: Int
)

@Serializable
sealed class RecordPayload {
    abstract val categoryTitle: String

    @Serializable
    @SerialName("benchmark")
    data class Benchmark(val result: BenchmarkRunResult) : RecordPayload() {
        override val categoryTitle: String get() = "基准测速"
    }

    @Serializable
    @SerialName("stress")
    data class Stress(val result: StressTestResult) : RecordPayload() {
        override val categoryTitle: String get() = "压力 & SLC/颗粒"
    }

    @Serializable
    @SerialName("occupancy")
    data class Occupancy(val result: OccupancyTestResult) : RecordPayload() {
        override val categoryTitle: String get() = "满盘衰减模拟"
    }

    @Serializable
    @SerialName("diagnostics")
    data class Diagnostics(val result: ConnectionDiagnosisResult) : RecordPayload() {
        override val categoryTitle: String get() = "外设连接诊断"
    }

    @Serializable
    @SerialName("scenarios")
    data class Scenarios(val result: ScenarioSuiteResult) : RecordPayload() {
        override val categoryTitle: String get() = "真实场景测试"
    }
}

@Serializable
data class HistoryRecord(
    val id: String = UUID.randomUUID().toString(),
    val timestampEpochMs: Long = System.currentTimeMillis(),
    val targetId: String,
    val targetName: String,
    val isExternal: Boolean,
    val fileSystemType: String,
    val deviceSnapshot: DeviceSnapshot,
    val payload: RecordPayload
)

data class ReferenceBaseline(
    val id: String,
    val name: String,
    val seqReadMBps: Double,
    val seqWriteMBps: Double,
    val random4KReadIOPS: Double,
    val notes: String
) {
    companion object {
        val builtInTiers = listOf(
            ReferenceBaseline(
                id = "ufs_4_0",
                name = "旗舰 UFS 4.0 内置闪存",
                seqReadMBps = 4000.0,
                seqWriteMBps = 2800.0,
                random4KReadIOPS = 85000.0,
                notes = "骁龙 8 Gen 2/3/Elite / 天玑 9300/9400 旗舰标准"
            ),
            ReferenceBaseline(
                id = "ufs_3_1",
                name = "主流 UFS 3.1 内置闪存",
                seqReadMBps = 2000.0,
                seqWriteMBps = 1200.0,
                random4KReadIOPS = 55000.0,
                notes = "中高端手机常见配置"
            ),
            ReferenceBaseline(
                id = "usb3_gen2_ssd",
                name = "USB 3.2 Gen 2 外置 SSD (10Gbps)",
                seqReadMBps = 960.0,
                seqWriteMBps = 880.0,
                random4KReadIOPS = 16000.0,
                notes = "支持 4K60/120 ProRes/Log 外录"
            ),
            ReferenceBaseline(
                id = "uhs1_sd",
                name = "UHS-I MicroSD 卡 / 入门 U盘",
                seqReadMBps = 95.0,
                seqWriteMBps = 70.0,
                random4KReadIOPS = 1500.0,
                notes = "适合照片与常规 H.265 视频"
            ),
            ReferenceBaseline(
                id = "usb2_otg",
                name = "USB 2.0 OTG 慢速盘/转接瓶颈",
                seqReadMBps = 38.0,
                seqWriteMBps = 26.0,
                random4KReadIOPS = 420.0,
                notes = "受限于 480 Mbps 总线或线材"
            )
        )
    }
}
