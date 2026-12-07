package com.starryskyehk.flashgauge.model

import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
data class SLCCacheAnalysis(
    val exhaustionDetected: Boolean,
    val exhaustionPointGB: Double?,
    val slcSpeedMBps: Double,
    val postCacheSpeedMBps: Double,
    val dropPercent: Double,
    val secondaryCliffGB: Double? = null,
    val secondaryPostSpeedMBps: Double? = null,
    val varianceReduction: Double,
    val thermalConfounderDetected: Boolean,
    val summary: String,
    val recommendation: String
)

@Serializable
enum class InferredNANDType(val displayName: String, val shortBadge: String) {
    HIGH_END_TLC("高规格 TLC / 旗舰 UFS 4.0/SSD", "旗舰 TLC"),
    MAINSTREAM_TLC("主流 TLC 颗粒", "主流 TLC"),
    QLC("疑似 QLC 颗粒", "疑似 QLC"),
    ENTRY_FLASH("入门级闪存 / eMMC / 存储卡", "入门闪存"),
    INTERFACE_LIMITED("接口/总线瓶颈受限", "接口受限"),
    INCONCLUSIVE("数据不足，需延长持续写入", "待深入测试")
}

@Serializable
data class EvidenceFactor(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val measuredValue: String,
    val interpretation: String,
    val weightLabel: String
)

@Serializable
data class VideoReadiness(
    val supports4K30: Boolean,
    val supports4K60: Boolean,
    val supports4K120OrRaw: Boolean,
    val bottleneckNote: String
)

@Serializable
data class NANDInferenceReport(
    val inferredType: InferredNANDType,
    val confidencePercent: Int,
    val evidence: List<EvidenceFactor>,
    val lifespanAdvice: String,
    val recommendedFreeSpacePercent: Int,
    val videoReadiness: VideoReadiness,
    val disclaimer: String
)

@Serializable
data class StressTestResult(
    val id: String = UUID.randomUUID().toString(),
    val config: StressConfig,
    val samples: List<SpeedSample>,
    val totalWrittenGB: Double,
    val durationSeconds: Double,
    val peakMBps: Double,
    val averageMBps: Double,
    val minMBps: Double,
    val peakThermalLevel: Int,
    val stoppedForThermal: Boolean,
    val slcAnalysis: SLCCacheAnalysis,
    val nandReport: NANDInferenceReport
)

@Serializable
data class OccupancyPoint(
    val id: String = UUID.randomUUID().toString(),
    val targetOccupancyPercent: Double,
    val actualOccupancyPercent: Double,
    val seqWriteMBps: Double,
    val seqReadMBps: Double,
    val rand4KWriteIOPS: Double,
    val rand4KReadIOPS: Double,
    val isBaseline: Boolean
)

@Serializable
data class OccupancyTestResult(
    val id: String = UUID.randomUUID().toString(),
    val points: List<OccupancyPoint>,
    val degradationKneePercent: Double?,
    val seqWriteDropPercent: Double,
    val rand4KWriteDropPercent: Double,
    val summary: String,
    val recommendation: String
)

@Serializable
enum class LinkSpeedTier(val displayName: String, val shortName: String) {
    USB2("USB 2.0 (480 Mbps)", "USB 2.0"),
    UHS1_OR_LIMITED("UHS-I / 受限 USB 3.0", "UHS-I/受限"),
    USB3_GEN1("USB 3.2 Gen 1 (5 Gbps)", "5 Gbps"),
    USB3_GEN2("USB 3.2 Gen 2 (10 Gbps)", "10 Gbps"),
    USB4_OR_GEN2X2("USB 3.2 Gen 2x2 / USB4 (20–40 Gbps)", "20-40 Gbps")
}

@Serializable
data class ConnectionDiagnosisResult(
    val id: String = UUID.randomUUID().toString(),
    val volumeMetadata: VolumeMetadata,
    val hostPortSpec: HostUSBPortSpec,
    val estimatedTier: LinkSpeedTier,
    val peakSeqReadMBps: Double,
    val peakSeqWriteMBps: Double,
    val burstLatencyAvgMs: Double,
    val burstLatencyP99Ms: Double,
    val stutterCount: Int,
    val jitterCVPercent: Double,
    val burstSamples: List<SpeedSample>,
    val cableBottleneckSuspected: Boolean,
    val hostPortBottleneck: Boolean,
    val safOverheadNote: String,
    val fileSystemAudit: List<String>,
    val videoReadiness: VideoReadiness,
    val healthScore: Int,
    val verdict: String,
    val recommendations: List<String>
)

@Serializable
enum class ScenarioKind(val title: String, val subtitle: String) {
    VIDEO_4K60_STREAM("4K60 高码率视频录制流", "模拟 ≥220 MB/s 持续录制码流，监测逐秒掉帧风险"),
    RAW_PHOTO_BURST("RAW 相机连拍突发写入", "连续写入 24 帧 32 MB RAW 图像并强制落盘"),
    GAME_ASSET_LOAD("大型游戏资源冷加载", "混合大包与着色器小文件读取，换算 2GB 关卡加载耗时"),
    PHOTO_SMALL_FILES("相册/微信小文件高频读写", "在多级目录中创建、读取、删除 300 个小文件"),
    LARGE_FILE_COPY("大文件导出与备份复制", "同卷读取+写入+刷盘，估算 10GB/50GB 拷贝时间")
}

@Serializable
data class ScenarioItemResult(
    val id: String = UUID.randomUUID().toString(),
    val kind: ScenarioKind,
    val title: String,
    val primaryMetricLabel: String,
    val primaryMetricValue: String,
    val secondaryDetails: List<String>,
    val score: Int,
    val passed: Boolean,
    val verdict: String,
    val durationSeconds: Double
)

@Serializable
data class ScenarioSuiteResult(
    val id: String = UUID.randomUUID().toString(),
    val items: List<ScenarioItemResult>,
    val overallScore: Int,
    val overallVerdict: String,
    val totalDurationSeconds: Double
)
