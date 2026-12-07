package com.starryskyehk.flashgauge.engine

import com.starryskyehk.flashgauge.model.LatencyStats
import com.starryskyehk.flashgauge.model.StabilityRating
import com.starryskyehk.flashgauge.model.StatisticsSummary
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sqrt

object StatisticsCalculator {
    fun summarize(values: List<Double>): StatisticsSummary {
        if (values.isEmpty()) {
            return StatisticsSummary(
                samples = emptyList(),
                median = 0.0,
                mean = 0.0,
                min = 0.0,
                max = 0.0,
                stdDev = 0.0,
                cvPercent = 0.0,
                iqr = 0.0,
                stability = StabilityRating.EXCELLENT
            )
        }

        val sorted = values.sorted()
        val count = sorted.size
        val medianVal = percentile(sorted, 0.5)
        val meanVal = values.sum() / count.toDouble()
        val minVal = sorted.first()
        val maxVal = sorted.last()

        val stdDevVal = if (count > 1) {
            val variance = values.sumOf { x ->
                val d = x - meanVal
                d * d
            } / (count - 1).toDouble()
            sqrt(max(variance, 0.0))
        } else {
            0.0
        }

        val cv = if (meanVal > 0.0) (stdDevVal / meanVal) * 100.0 else 0.0
        val q1 = percentile(sorted, 0.25)
        val q3 = percentile(sorted, 0.75)
        val iqrVal = max(0.0, q3 - q1)
        val rating = stabilityRating(cv, count)

        return StatisticsSummary(
            samples = values,
            median = medianVal,
            mean = meanVal,
            min = minVal,
            max = maxVal,
            stdDev = stdDevVal,
            cvPercent = cv,
            iqr = iqrVal,
            stability = rating
        )
    }

    fun percentile(sorted: List<Double>, p: Double): Double {
        if (sorted.isEmpty()) return 0.0
        if (sorted.size == 1) return sorted[0]
        val clampedP = p.coerceIn(0.0, 1.0)
        val index = clampedP * (sorted.size - 1)
        val lower = floor(index).toInt()
        val upper = ceil(index).toInt()
        if (lower == upper) return sorted[lower]
        val weight = index - lower.toDouble()
        return sorted[lower] * (1.0 - weight) + sorted[upper] * weight
    }

    fun latencyStats(valuesUs: List<Double>): LatencyStats {
        if (valuesUs.isEmpty()) {
            return LatencyStats(0.0, 0.0, 0.0, 0.0, 0.0)
        }
        val sorted = valuesUs.sorted()
        return LatencyStats(
            avgUs = valuesUs.sum() / valuesUs.size.toDouble(),
            p50Us = percentile(sorted, 0.50),
            p95Us = percentile(sorted, 0.95),
            p99Us = percentile(sorted, 0.99),
            maxUs = sorted.last()
        )
    }

    fun movingMedian(values: List<Double>, window: Int): List<Double> {
        if (values.isEmpty() || window <= 1) return values
        val half = window / 2
        return values.indices.map { idx ->
            val lo = maxOf(0, idx - half)
            val hi = minOf(values.size - 1, idx + half)
            val slice = values.subList(lo, hi + 1).sorted()
            percentile(slice, 0.5)
        }
    }

    fun stabilityRating(cvPercent: Double, sampleCount: Int = 3): StabilityRating {
        if (sampleCount < 2) return StabilityRating.GOOD
        return when {
            cvPercent < 5.0 -> StabilityRating.EXCELLENT
            cvPercent < 12.0 -> StabilityRating.GOOD
            cvPercent < 25.0 -> StabilityRating.MODERATE
            else -> StabilityRating.UNSTABLE
        }
    }

    fun diagnoseVariance(
        primarySummary: StatisticsSummary?,
        secondarySummary: StatisticsSummary?,
        initialThermal: Int,
        peakThermal: Int
    ): String {
        val worst = listOfNotNull(primarySummary, secondarySummary).maxByOrNull { it.cvPercent }
            ?: return "未检测到足够的重复测试样本。"

        if (worst.samples.size < 2) {
            return "当前仅运行了 1 轮测试，建议至少重复 3 次或 6 次以获得中位数与波动率评估。"
        }

        val cvStr = String.format("%.1f%%", worst.cvPercent)
        val minMaxRatio = if (worst.max > 0) (worst.max - worst.min) / worst.max * 100.0 else 0.0
        val dropStr = String.format("%.1f%%", minMaxRatio)

        return when (worst.stability) {
            StabilityRating.EXCELLENT ->
                "多次复测高度一致（最大变异系数 CV = $cvStr），闪存控制器响应稳定，中位数代表性强。"
            StabilityRating.GOOD ->
                "测试结果稳定（CV = $cvStr，极差幅度 $dropStr），处于正常 NAND 与系统调度波动范围内。"
            StabilityRating.MODERATE ->
                if (peakThermal > initialThermal && peakThermal >= 2) {
                    "结果波动偏大（CV = $cvStr），且检测到设备温升（热状态 $initialThermal → $peakThermal），可能存在轻度热降频或背景 GC 干扰。"
                } else {
                    "结果存在一定波动（CV = $cvStr，高低差 $dropStr），建议启用“预热轮次”或适当延长“轮间冷却”后再次验证。"
                }
            StabilityRating.UNSTABLE -> {
                val first = worst.samples.firstOrNull()
                val last = worst.samples.lastOrNull()
                if (first != null && last != null && last < first * 0.72) {
                    if (peakThermal >= 2) {
                        "结果显著下跌且波动剧烈（CV = $cvStr，首轮与末轮明显衰减），高度怀疑触发了热节流或单次已触及 SLC 缓存边界。"
                    } else {
                        "后期轮次速率明显滑落（CV = $cvStr），说明测试数据量可能超过了浅层 SLC 缓存或触发了主控垃圾回收。"
                    }
                } else {
                    "多次测量离散度过高（CV = $cvStr），建议关闭后台高负载任务并使用“中位数”作为核心参考。"
                }
            }
        }
    }
}
