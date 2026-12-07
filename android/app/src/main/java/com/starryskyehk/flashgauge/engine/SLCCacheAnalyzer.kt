package com.starryskyehk.flashgauge.engine

import com.starryskyehk.flashgauge.model.SLCCacheAnalysis
import com.starryskyehk.flashgauge.model.SpeedSample
import kotlin.math.max
import kotlin.math.min

object SLCCacheAnalyzer {
    private data class StepCandidate(
        val splitIndex: Int,
        val leftMean: Double,
        val rightMean: Double,
        val dropRatio: Double,
        val varianceReduction: Double
    )

    fun analyze(samples: List<SpeedSample>): SLCCacheAnalysis {
        if (samples.size < 8) {
            val avg = if (samples.isEmpty()) 0.0 else samples.map { it.instantMBps }.average()
            return SLCCacheAnalysis(
                exhaustionDetected = false,
                exhaustionPointGB = null,
                slcSpeedMBps = avg,
                postCacheSpeedMBps = avg,
                dropPercent = 0.0,
                secondaryCliffGB = null,
                secondaryPostSpeedMBps = null,
                varianceReduction = 0.0,
                thermalConfounderDetected = false,
                summary = "采样点不足（需至少 8 个连续写入采样点），无法可靠定位 SLC 缓存耗尽拐点。",
                recommendation = "建议将持续写入目标容量设置为 ≥ 5 GB，以确保采样覆盖完整缓存区间。"
            )
        }

        val rawSpeeds = samples.map { it.instantMBps }
        val smoothed = StatisticsCalculator.movingMedian(rawSpeeds, window = 5)
        val totalWrittenGB = samples.last().writtenGB - samples.first().writtenGB

        val primary = findBestStepDown(smoothed, samples, totalWrittenGB)
        if (primary == null) {
            val medianSpeed = StatisticsCalculator.summarize(smoothed).median
            val maxThermal = samples.maxOfOrNull { it.thermalLevel } ?: 0
            return SLCCacheAnalysis(
                exhaustionDetected = false,
                exhaustionPointGB = null,
                slcSpeedMBps = medianSpeed,
                postCacheSpeedMBps = medianSpeed,
                dropPercent = 0.0,
                secondaryCliffGB = null,
                secondaryPostSpeedMBps = null,
                varianceReduction = 0.0,
                thermalConfounderDetected = maxThermal >= 2,
                summary = String.format(
                    "在 %.2f GB 持续写入过程中未检测到明显的 SLC 缓存耗尽跌落，全程稳态速率约为 %.0f MB/s。",
                    totalWrittenGB,
                    medianSpeed
                ),
                recommendation = "可能原因：1）设备采用大缓存或直写特性使测试容量未耗尽缓存；2）受 USB OTG 总线速率上限约束。如需探底，可增大持续写入容量。"
            )
        }

        val pointGB = samples[primary.splitIndex].writtenGB
        val loTherm = max(0, primary.splitIndex - 3)
        val hiTherm = min(samples.size - 1, primary.splitIndex + 3)
        val preMaxThermal = samples.subList(0, max(1, loTherm + 1)).maxOfOrNull { it.thermalLevel } ?: 0
        val aroundThermal = samples.subList(loTherm, hiTherm + 1).maxOfOrNull { it.thermalLevel } ?: 0
        val thermalConfounder = aroundThermal >= 2 && aroundThermal > preMaxThermal

        var secondaryCliffGB: Double? = null
        var secondaryPostSpeed: Double? = null
        val postStart = primary.splitIndex + 2
        if (samples.size - postStart >= 8) {
            val postValues = smoothed.subList(postStart, smoothed.size)
            val postSamples = samples.subList(postStart, samples.size)
            val postSpan = postSamples.last().writtenGB - postSamples.first().writtenGB
            val secondary = findBestStepDown(
                values = postValues,
                samples = postSamples,
                totalWrittenGB = postSpan,
                minDropRatio = 0.25,
                minVarianceReduction = 0.28
            )
            if (secondary != null) {
                secondaryCliffGB = postSamples[secondary.splitIndex].writtenGB
                secondaryPostSpeed = secondary.rightMean
            }
        }

        val dropPercent = primary.dropRatio * 100.0
        var summaryText = String.format(
            "在写入约 %.2f GB 时触发 SLC 缓存耗尽拐点：缓内高速均值 %.0f MB/s → 缓外真实直写速率 %.0f MB/s（下跌 %.1f%%）。",
            pointGB,
            primary.leftMean,
            primary.rightMean,
            dropPercent
        )
        if (secondaryCliffGB != null && secondaryPostSpeed != null) {
            summaryText += String.format(" 约 %.2f GB 后进入二段折叠/GC 降速区（约 %.0f MB/s）。", secondaryCliffGB, secondaryPostSpeed)
        }
        if (thermalConfounder) {
            summaryText += " 注意：拐点附近伴随设备温控升温（Thermal ≥ 2），部分降速可能叠加了热节流。"
        }

        val recText = when {
            primary.rightMean >= 440.0 ->
                String.format("缓外直写仍达 %.0f MB/s，高码率 4K120 / ProRes / RAW 长时间连续写入余量充足。", primary.rightMean)
            primary.rightMean >= 220.0 ->
                String.format("缓外直写 %.0f MB/s，可满足 4K60 持续录制；单次连续拷贝超过 %.1f GB 时可预期速度回落至此平台。", primary.rightMean, pointGB)
            else ->
                String.format("缓外直写跌至 %.0f MB/s，单次连续拷贝超过 %.1f GB 会明显变慢；建议保持充足可用空间并在大文件写入后留出空闲 GC 回收时间。", primary.rightMean, pointGB)
        }

        return SLCCacheAnalysis(
            exhaustionDetected = true,
            exhaustionPointGB = pointGB,
            slcSpeedMBps = primary.leftMean,
            postCacheSpeedMBps = primary.rightMean,
            dropPercent = dropPercent,
            secondaryCliffGB = secondaryCliffGB,
            secondaryPostSpeedMBps = secondaryPostSpeed,
            varianceReduction = primary.varianceReduction,
            thermalConfounderDetected = thermalConfounder,
            summary = summaryText,
            recommendation = recText
        )
    }

    private fun findBestStepDown(
        values: List<Double>,
        samples: List<SpeedSample>,
        totalWrittenGB: Double,
        minDropRatio: Double = 0.25,
        minVarianceReduction: Double = 0.30
    ): StepCandidate? {
        val n = values.size
        if (n < 8) return null

        val prefixSum = DoubleArray(n + 1)
        val prefixSq = DoubleArray(n + 1)
        for (i in 0 until n) {
            val v = values[i]
            prefixSum[i + 1] = prefixSum[i] + v
            prefixSq[i + 1] = prefixSq[i] + v * v
        }

        val totalSum = prefixSum[n]
        val totalSq = prefixSq[n]
        val totalMean = totalSum / n.toDouble()
        val totalSSE = max(0.0, totalSq - n.toDouble() * totalMean * totalMean)
        if (totalSSE <= 1e-6) return null

        val kMin = max(3, (n * 0.05).toInt())
        val kMax = min(n - 3, (n * 0.95).toInt())
        if (kMin > kMax) return null

        val minPostSpanGB = min(0.5, totalWrittenGB * 0.15)
        val endGB = samples.last().writtenGB

        var bestSSE = Double.MAX_VALUE
        var bestCandidate: StepCandidate? = null

        for (k in kMin..kMax) {
            val leftCount = k.toDouble()
            val rightCount = (n - k).toDouble()
            val leftSum = prefixSum[k]
            val rightSum = totalSum - leftSum
            val leftMean = leftSum / leftCount
            val rightMean = rightSum / rightCount

            if (leftMean <= 0.0 || rightMean >= leftMean) continue
            val dropRatio = (leftMean - rightMean) / leftMean
            if (dropRatio < minDropRatio) continue

            val postSpan = endGB - samples[k].writtenGB
            if (postSpan < minPostSpanGB) continue

            val leftSSE = max(0.0, prefixSq[k] - leftCount * leftMean * leftMean)
            val rightSSE = max(0.0, (totalSq - prefixSq[k]) - rightCount * rightMean * rightMean)
            val combinedSSE = leftSSE + rightSSE

            if (combinedSSE < bestSSE) {
                val reduction = 1.0 - (combinedSSE / totalSSE)
                if (reduction >= minVarianceReduction) {
                    bestSSE = combinedSSE
                    bestCandidate = StepCandidate(
                        splitIndex = k,
                        leftMean = leftMean,
                        rightMean = rightMean,
                        dropRatio = dropRatio,
                        varianceReduction = reduction
                    )
                }
            }
        }

        return bestCandidate
    }
}
