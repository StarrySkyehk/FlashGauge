import Foundation

enum StatisticsCalculator {
    static func summarize(_ values: [Double]) -> StatisticsSummary {
        guard !values.isEmpty else {
            return StatisticsSummary(
                samples: [],
                median: 0,
                mean: 0,
                min: 0,
                max: 0,
                stdDev: 0,
                cvPercent: 0,
                iqr: 0,
                stability: .excellent
            )
        }

        let sorted = values.sorted()
        let count = sorted.count
        let medianVal = percentile(sorted, p: 0.5)
        let sum = values.reduce(0, +)
        let meanVal = sum / Double(count)
        let minVal = sorted.first ?? 0
        let maxVal = sorted.last ?? 0

        let stdDevVal: Double
        if count > 1 {
            let variance = values.reduce(0.0) { partial, x in
                let d = x - meanVal
                return partial + d * d
            } / Double(count - 1)
            stdDevVal = sqrt(max(variance, 0))
        } else {
            stdDevVal = 0
        }

        let cv = meanVal > 0 ? (stdDevVal / meanVal) * 100.0 : 0.0
        let q1 = percentile(sorted, p: 0.25)
        let q3 = percentile(sorted, p: 0.75)
        let iqrVal = max(0, q3 - q1)
        let rating = stabilityRating(cvPercent: cv, sampleCount: count)

        return StatisticsSummary(
            samples: values,
            median: medianVal,
            mean: meanVal,
            min: minVal,
            max: maxVal,
            stdDev: stdDevVal,
            cvPercent: cv,
            iqr: iqrVal,
            stability: rating
        )
    }

    /// Linear-interpolated percentile on an already-sorted array (`p` in 0...1).
    static func percentile(_ sorted: [Double], p: Double) -> Double {
        guard !sorted.isEmpty else { return 0 }
        if sorted.count == 1 { return sorted[0] }
        let clampedP = min(max(p, 0), 1)
        let index = clampedP * Double(sorted.count - 1)
        let lower = Int(floor(index))
        let upper = Int(ceil(index))
        if lower == upper {
            return sorted[lower]
        }
        let weight = index - Double(lower)
        return sorted[lower] * (1.0 - weight) + sorted[upper] * weight
    }

    static func latencyStats(fromMicroseconds values: [Double]) -> LatencyStats {
        guard !values.isEmpty else {
            return LatencyStats(avgUs: 0, p50Us: 0, p95Us: 0, p99Us: 0, maxUs: 0)
        }
        let sorted = values.sorted()
        let avg = values.reduce(0, +) / Double(values.count)
        return LatencyStats(
            avgUs: avg,
            p50Us: percentile(sorted, p: 0.50),
            p95Us: percentile(sorted, p: 0.95),
            p99Us: percentile(sorted, p: 0.99),
            maxUs: sorted.last ?? 0
        )
    }

    static func movingMedian(_ values: [Double], window: Int) -> [Double] {
        guard !values.isEmpty, window > 1 else { return values }
        let half = window / 2
        return values.indices.map { idx in
            let lo = max(0, idx - half)
            let hi = min(values.count - 1, idx + half)
            let slice = values[lo...hi].sorted()
            return percentile(slice, p: 0.5)
        }
    }

    static func stabilityRating(cvPercent: Double, sampleCount: Int = 3) -> StabilityRating {
        if sampleCount < 2 {
            return .good
        }
        if cvPercent < 5.0 {
            return .excellent
        } else if cvPercent < 12.0 {
            return .good
        } else if cvPercent < 25.0 {
            return .moderate
        } else {
            return .unstable
        }
    }

    static func diagnoseVariance(
        primarySummary: StatisticsSummary?,
        secondarySummary: StatisticsSummary?,
        initialThermal: Int,
        peakThermal: Int
    ) -> String {
        let summaries = [primarySummary, secondarySummary].compactMap { $0 }
        guard let worst = summaries.max(by: { $0.cvPercent < $1.cvPercent }) else {
            return "未检测到足够的重复测试样本。"
        }

        if worst.samples.count < 2 {
            return "当前仅运行了 1 轮测试，建议至少重复 3 次或 6 次以获得中位数与波动率评估。"
        }

        let cvStr = String(format: "%.1f%%", worst.cvPercent)
        let minMaxRatio = worst.max > 0 ? (worst.max - worst.min) / worst.max * 100.0 : 0
        let dropStr = String(format: "%.1f%%", minMaxRatio)

        switch worst.stability {
        case .excellent:
            return "多次复测高度一致（最大变异系数 CV = \(cvStr)），控制器响应稳定，中位数代表性强。"
        case .good:
            return "测试结果稳定（CV = \(cvStr)，极差幅度 \(dropStr)），处于正常 NAND 与系统调度波动范围内。"
        case .moderate:
            if peakThermal > initialThermal && peakThermal >= 2 {
                return "结果波动偏大（CV = \(cvStr)），且检测到设备温升（热状态 \(initialThermal) → \(peakThermal)），可能存在轻度热降频或背景 GC 干扰。"
            }
            return "结果存在一定波动（CV = \(cvStr)，高低差 \(dropStr)），建议启用“预热轮次”或适当延长“轮间冷却”后再次验证。"
        case .unstable:
            if let first = worst.samples.first, let last = worst.samples.last, last < first * 0.72 {
                if peakThermal >= 2 {
                    return "结果显著下跌且波动剧烈（CV = \(cvStr)，首轮与末轮明显衰减），高度怀疑触发了热节流或单次已触及 SLC 缓存边界。"
                }
                return "后期轮次速率明显滑落（CV = \(cvStr)），说明测试数据量可能超过了浅层 SLC 缓存或触发了主控垃圾回收。"
            }
            return "多次测量离散度过高（CV = \(cvStr)），建议关闭后台高负载任务并使用“中位数”作为核心参考。"
        }
    }
}
