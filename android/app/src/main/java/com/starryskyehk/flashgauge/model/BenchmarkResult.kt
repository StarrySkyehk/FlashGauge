package com.starryskyehk.flashgauge.model

import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
enum class StabilityRating(val label: String, val description: String) {
    EXCELLENT("极稳", "变异系数 CV < 5%，多次测量高度一致"),
    GOOD("稳定", "变异系数 CV 5–12%，属于正常硬件与系统调度波动"),
    MODERATE("波动较大", "变异系数 CV 12–25%，可能受温控降频或缓存影响"),
    UNSTABLE("极不稳定", "变异系数 CV ≥ 25%，存在显著降速或缓存跌落")
}

@Serializable
data class StatisticsSummary(
    val samples: List<Double>,
    val median: Double,
    val mean: Double,
    val min: Double,
    val max: Double,
    val stdDev: Double,
    val cvPercent: Double,
    val iqr: Double,
    val stability: StabilityRating
)

@Serializable
data class LatencyStats(
    val avgUs: Double,
    val p50Us: Double,
    val p95Us: Double,
    val p99Us: Double,
    val maxUs: Double
)

@Serializable
data class Random4KMetric(
    val queueDepth: Int,
    val iops: StatisticsSummary,
    val mbps: StatisticsSummary,
    val latency: LatencyStats
)

@Serializable
data class SpeedSample(
    val id: String = UUID.randomUUID().toString(),
    val elapsedSeconds: Double,
    val writtenGB: Double,
    val instantMBps: Double,
    val rollingAvgMBps: Double,
    val thermalLevel: Int = 0,
    val latencyMs: Double = 0.0
)

@Serializable
data class BenchmarkRunResult(
    val id: String = UUID.randomUUID().toString(),
    val config: BenchmarkConfig,
    val seqWrite: StatisticsSummary? = null,
    val seqRead: StatisticsSummary? = null,
    val mixed: StatisticsSummary? = null,
    val random4KWriteQ1: Random4KMetric? = null,
    val random4KReadQ1: Random4KMetric? = null,
    val random4KWriteHighQD: Random4KMetric? = null,
    val random4KReadHighQD: Random4KMetric? = null,
    val timelineSamples: List<SpeedSample> = emptyList(),
    val initialThermalLevel: Int = 0,
    val peakThermalLevel: Int = 0,
    val stabilityDiagnosis: String = "",
    val totalDurationSeconds: Double = 0.0
)
