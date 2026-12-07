import Foundation

enum SLCCacheAnalyzer {
    /// Analyzes sustained write speed samples using moving-median smoothing and exact O(n)
    /// two-segment piecewise-constant step change-point detection.
    static func analyze(samples: [SpeedSample]) -> SLCCacheAnalysis {
        guard samples.count >= 8 else {
            let avg = samples.isEmpty ? 0 : samples.map(\.instantMBps).reduce(0, +) / Double(samples.count)
            return SLCCacheAnalysis(
                exhaustionDetected: false,
                exhaustionPointGB: nil,
                slcSpeedMBps: avg,
                postCacheSpeedMBps: avg,
                dropPercent: 0,
                secondaryCliffGB: nil,
                secondaryPostSpeedMBps: nil,
                varianceReduction: 0,
                thermalConfounderDetected: false,
                summary: "采样点不足（需至少 8 个连续写入采样点），无法可靠定位 SLC 缓存耗尽拐点。",
                recommendation: "建议将持续写入目标容量设置为 ≥ 5 GB，以确保采样覆盖完整缓存区间。"
            )
        }

        let rawSpeeds = samples.map(\.instantMBps)
        let smoothed = StatisticsCalculator.movingMedian(rawSpeeds, window: 5)
        let totalWrittenGB = (samples.last?.writtenGB ?? 0) - (samples.first?.writtenGB ?? 0)

        guard let primary = findBestStepDown(
            values: smoothed,
            samples: samples,
            totalWrittenGB: totalWrittenGB
        ) else {
            let medianSpeed = StatisticsCalculator.summarize(smoothed).median
            let maxThermal = samples.map(\.thermalLevel).max() ?? 0
            return SLCCacheAnalysis(
                exhaustionDetected: false,
                exhaustionPointGB: nil,
                slcSpeedMBps: medianSpeed,
                postCacheSpeedMBps: medianSpeed,
                dropPercent: 0,
                secondaryCliffGB: nil,
                secondaryPostSpeedMBps: nil,
                varianceReduction: 0,
                thermalConfounderDetected: maxThermal >= 2,
                summary: String(
                    format: "在 %.2f GB 持续写入过程中未检测到明显的 SLC 缓存耗尽跌落，全程稳态速率约为 %.0f MB/s。",
                    totalWrittenGB,
                    medianSpeed
                ),
                recommendation: "可能原因：1）设备采用大缓存或直写特性使测试容量未耗尽缓存；2）受 USB 接口速率上限约束。如需探底，可增大持续写入容量。"
            )
        }

        let splitSample = samples[primary.splitIndex]
        let pointGB = splitSample.writtenGB

        // Check for thermal confounder around the cliff (+/- 3 samples)
        let loTherm = max(0, primary.splitIndex - 3)
        let hiTherm = min(samples.count - 1, primary.splitIndex + 3)
        let preMaxThermal = samples[0...max(0, loTherm)].map(\.thermalLevel).max() ?? 0
        let aroundThermal = samples[loTherm...hiTherm].map(\.thermalLevel).max() ?? 0
        let thermalConfounder = aroundThermal >= 2 && aroundThermal > preMaxThermal

        // Search post-cliff region for optional secondary GC / QLC folding cliff
        var secondaryCliffGB: Double?
        var secondaryPostSpeed: Double?
        let postSliceStart = primary.splitIndex + 2
        if samples.count - postSliceStart >= 8 {
            let postValues = Array(smoothed[postSliceStart...])
            let postSamples = Array(samples[postSliceStart...])
            let postSpanGB = (postSamples.last?.writtenGB ?? 0) - (postSamples.first?.writtenGB ?? 0)
            if let secondary = findBestStepDown(
                values: postValues,
                samples: postSamples,
                totalWrittenGB: postSpanGB,
                minDropRatio: 0.25,
                minVarianceReduction: 0.28
            ) {
                secondaryCliffGB = postSamples[secondary.splitIndex].writtenGB
                secondaryPostSpeed = secondary.rightMean
            }
        }

        let dropPercent = primary.dropRatio * 100.0
        var summaryText = String(
            format: "在写入约 %.2f GB 时触发 SLC 缓存耗尽拐点：缓内高速均值 %.0f MB/s → 缓外真实直写速率 %.0f MB/s（下跌 %.1f%%）。",
            pointGB,
            primary.leftMean,
            primary.rightMean,
            dropPercent
        )
        if let secGB = secondaryCliffGB, let secSpeed = secondaryPostSpeed {
            summaryText += String(format: " 约 %.2f GB 后进入二段折叠/GC 降速区（约 %.0f MB/s）。", secGB, secSpeed)
        }
        if thermalConfounder {
            summaryText += " 注意：拐点附近伴随系统热状态升温（Thermal ≥ 2），部分降速可能叠加了热节流。"
        }

        let recText: String
        if primary.rightMean >= 440 {
            recText = String(format: "缓外直写仍达 %.0f MB/s，大文件/ProRes 4K120 长时间连续写入余量充足。", primary.rightMean)
        } else if primary.rightMean >= 220 {
            recText = String(format: "缓外直写 %.0f MB/s，可满足 ProRes 4K60 持续写入；单次连续导入超过 %.1f GB 时可预期速度从峰值回落至此平台。", primary.rightMean, pointGB)
        } else {
            recText = String(format: "缓外直写跌至 %.0f MB/s，单次拷贝超过 %.1f GB 会明显变慢；建议保持足够可用空间并在写入大文件后留出空闲回收时间。", primary.rightMean, pointGB)
        }

        return SLCCacheAnalysis(
            exhaustionDetected: true,
            exhaustionPointGB: pointGB,
            slcSpeedMBps: primary.leftMean,
            postCacheSpeedMBps: primary.rightMean,
            dropPercent: dropPercent,
            secondaryCliffGB: secondaryCliffGB,
            secondaryPostSpeedMBps: secondaryPostSpeed,
            varianceReduction: primary.varianceReduction,
            thermalConfounderDetected: thermalConfounder,
            summary: summaryText,
            recommendation: recText
        )
    }

    private struct StepCandidate {
        let splitIndex: Int
        let leftMean: Double
        let rightMean: Double
        let dropRatio: Double
        let varianceReduction: Double
    }

    private static func findBestStepDown(
        values: [Double],
        samples: [SpeedSample],
        totalWrittenGB: Double,
        minDropRatio: Double = 0.25,
        minVarianceReduction: Double = 0.30
    ) -> StepCandidate? {
        let n = values.count
        guard n >= 8 else { return nil }

        // Prefix sums for O(n) exact SSE evaluation
        var prefixSum = [Double](repeating: 0, count: n + 1)
        var prefixSq = [Double](repeating: 0, count: n + 1)
        for i in 0..<n {
            let v = values[i]
            prefixSum[i + 1] = prefixSum[i] + v
            prefixSq[i + 1] = prefixSq[i] + v * v
        }

        let totalSum = prefixSum[n]
        let totalSq = prefixSq[n]
        let totalMean = totalSum / Double(n)
        let totalSSE = max(0, totalSq - Double(n) * totalMean * totalMean)
        guard totalSSE > 1e-6 else { return nil }

        let kMin = max(3, Int(Double(n) * 0.05))
        let kMax = min(n - 3, Int(Double(n) * 0.95))
        guard kMin <= kMax else { return nil }

        let minPostSpanGB = min(0.5, totalWrittenGB * 0.15)
        let endGB = samples.last?.writtenGB ?? 0

        var bestSSE = Double.greatestFiniteMagnitude
        var bestCandidate: StepCandidate?

        for k in kMin...kMax {
            let leftCount = Double(k)
            let rightCount = Double(n - k)
            let leftSum = prefixSum[k]
            let rightSum = totalSum - leftSum
            let leftMean = leftSum / leftCount
            let rightMean = rightSum / rightCount

            // Require a downward step (SLC -> post-cache)
            guard leftMean > 0, rightMean < leftMean else { continue }
            let dropRatio = (leftMean - rightMean) / leftMean
            guard dropRatio >= minDropRatio else { continue }

            // Ensure sufficient post-cliff span so transient hiccups aren't misclassified
            let postSpanGB = endGB - samples[k].writtenGB
            guard postSpanGB >= minPostSpanGB else { continue }

            let leftSSE = max(0, prefixSq[k] - leftCount * leftMean * leftMean)
            let rightSSE = max(0, (totalSq - prefixSq[k]) - rightCount * rightMean * rightMean)
            let combinedSSE = leftSSE + rightSSE

            if combinedSSE < bestSSE {
                let reduction = 1.0 - (combinedSSE / totalSSE)
                if reduction >= minVarianceReduction {
                    bestSSE = combinedSSE
                    bestCandidate = StepCandidate(
                        splitIndex: k,
                        leftMean: leftMean,
                        rightMean: rightMean,
                        dropRatio: dropRatio,
                        varianceReduction: reduction
                    )
                }
            }
        }

        return bestCandidate
    }
}
