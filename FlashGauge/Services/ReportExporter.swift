import Foundation
import SwiftUI
import UIKit

enum ReportExporter {
    @MainActor
    static func renderShareImage(for record: HistoryRecord) -> UIImage? {
        let renderer = ImageRenderer(content: ShareCardView(record: record))
        renderer.scale = 3.0
        return renderer.uiImage
    }

    static func exportJSON(record: HistoryRecord) throws -> URL {
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
        encoder.dateEncodingStrategy = .iso8601
        let data = try encoder.encode(record)
        let filename = "FlashGauge_\(sanitizedName(record.targetName))_\(timestampToken(record.timestamp)).json"
        let url = FileManager.default.temporaryDirectory.appendingPathComponent(filename)
        try data.write(to: url, options: .atomic)
        return url
    }

    static func exportCSV(record: HistoryRecord) throws -> URL {
        var lines: [String] = []
        lines.append("# FlashGauge Export,\(record.targetName),\(record.fileSystemType),\(ISO8601DateFormatter().string(from: record.timestamp))")

        switch record.payload {
        case let .benchmark(b):
            lines.append("Metric,QueueDepth,Median,Min,Max,Mean,CV_Percent,Stability")
            if let sr = b.seqRead {
                lines.append(statCSVRow(name: "Sequential_Read_MBps", qd: 1, s: sr))
            }
            if let sw = b.seqWrite {
                lines.append(statCSVRow(name: "Sequential_Write_MBps", qd: 1, s: sw))
            }
            if let mx = b.mixed {
                lines.append(statCSVRow(name: "Mixed_IO_MBps", qd: 1, s: mx))
            }
            if let r1 = b.random4KReadQ1 {
                lines.append(statCSVRow(name: "Random_4K_Read_IOPS", qd: r1.queueDepth, s: r1.iops))
                lines.append(statCSVRow(name: "Random_4K_Read_MBps", qd: r1.queueDepth, s: r1.mbps))
            }
            if let w1 = b.random4KWriteQ1 {
                lines.append(statCSVRow(name: "Random_4K_Write_IOPS", qd: w1.queueDepth, s: w1.iops))
                lines.append(statCSVRow(name: "Random_4K_Write_MBps", qd: w1.queueDepth, s: w1.mbps))
            }
            if let rh = b.random4KReadHighQD {
                lines.append(statCSVRow(name: "Random_4K_Read_IOPS", qd: rh.queueDepth, s: rh.iops))
            }
            if let wh = b.random4KWriteHighQD {
                lines.append(statCSVRow(name: "Random_4K_Write_IOPS", qd: wh.queueDepth, s: wh.iops))
            }
        case let .stress(s):
            lines.append("Elapsed_Sec,Written_GB,Instant_MBps,RollingAvg_MBps,ThermalLevel,Latency_ms")
            for p in s.samples {
                lines.append(String(format: "%.3f,%.4f,%.2f,%.2f,%d,%.2f", p.elapsedSeconds, p.writtenGB, p.instantMBps, p.rollingAvgMBps, p.thermalLevel, p.latencyMs))
            }
        case let .occupancy(o):
            lines.append("TargetOcc_Pct,ActualOcc_Pct,SeqWrite_MBps,SeqRead_MBps,Rand4KWrite_IOPS,Rand4KRead_IOPS")
            for p in o.points {
                lines.append(String(format: "%.1f,%.2f,%.2f,%.2f,%.1f,%.1f", p.targetOccupancyPercent, p.actualOccupancyPercent, p.seqWriteMBps, p.seqReadMBps, p.rand4KWriteIOPS, p.rand4KReadIOPS))
            }
        case let .diagnostics(d):
            lines.append("Burst_Index,Elapsed_Sec,Speed_MBps,Latency_ms")
            for (idx, p) in d.burstSamples.enumerated() {
                lines.append(String(format: "%d,%.3f,%.2f,%.2f", idx + 1, p.elapsedSeconds, p.instantMBps, p.latencyMs))
            }
        case let .scenarios(sc):
            lines.append("Scenario,PrimaryMetricLabel,PrimaryMetricValue,Score,Passed,Duration_Sec")
            for item in sc.items {
                lines.append("\"\(item.title)\",\"\(item.primaryMetricLabel)\",\"\(item.primaryMetricValue)\",\(item.score),\(item.passed),\(String(format: "%.2f", item.durationSeconds))")
            }
        }

        let csvString = lines.joined(separator: "\n")
        let filename = "FlashGauge_\(sanitizedName(record.targetName))_\(timestampToken(record.timestamp)).csv"
        let url = FileManager.default.temporaryDirectory.appendingPathComponent(filename)
        try csvString.write(to: url, atomically: true, encoding: .utf8)
        return url
    }

    static func exportMarkdown(record: HistoryRecord) -> String {
        var md = """
        ### FlashGauge 存储测速报告
        - **时间**: \(FGFormat.dateFull(record.timestamp))
        - **设备**: \(record.deviceSnapshot.modelName) (iOS \(record.deviceSnapshot.iosVersion))
        - **目标卷**: \(record.targetName) (\(record.fileSystemType), 已用 \(String(format: "%.1f%%", record.deviceSnapshot.occupancyPercent)))
        - **测试类型**: \(record.payload.categoryTitle)

        """

        switch record.payload {
        case let .benchmark(b):
            if let sr = b.seqRead {
                md += String(format: "- **顺序读取**: 中位数 %.1f MB/s (最小 %.1f / 最大 %.1f, CV %.1f%% %@)\n", sr.median, sr.min, sr.max, sr.cvPercent, sr.stability.label)
            }
            if let sw = b.seqWrite {
                md += String(format: "- **顺序写入**: 中位数 %.1f MB/s (最小 %.1f / 最大 %.1f, CV %.1f%% %@)\n", sw.median, sw.min, sw.max, sw.cvPercent, sw.stability.label)
            }
            if let r4k = b.random4KReadHighQD ?? b.random4KReadQ1 {
                md += String(format: "- **随机 4K 读取 (Q%d)**: %.0f IOPS (%.2f MB/s, P99 %@)\n", r4k.queueDepth, r4k.iops.median, r4k.mbps.median, FGFormat.latencyUs(r4k.latency.p99Us))
            }
            if let w4k = b.random4KWriteHighQD ?? b.random4KWriteQ1 {
                md += String(format: "- **随机 4K 写入 (Q%d)**: %.0f IOPS (%.2f MB/s, P99 %@)\n", w4k.queueDepth, w4k.iops.median, w4k.mbps.median, FGFormat.latencyUs(w4k.latency.p99Us))
            }
            md += "- **稳定性诊断**: \(b.stabilityDiagnosis)\n"
        case let .stress(s):
            md += String(format: "- **累计写入**: %.2f GB | 峰值 %.0f MB/s | 均速 %.0f MB/s\n", s.totalWrittenGB, s.peakMBps, s.averageMBps)
            md += "- **SLC 分析**: \(s.slcAnalysis.summary)\n"
            md += "- **颗粒推断**: \(s.nandReport.inferredType.displayName) (置信度 \(s.nandReport.confidencePercent)%)\n"
        case let .occupancy(o):
            md += "- **满盘衰减总结**: \(o.summary)\n"
            md += "- **建议**: \(o.recommendation)\n"
        case let .diagnostics(d):
            md += "- **链路等级**: \(d.estimatedTier.displayName) | 健康分 \(d.healthScore)/100\n"
            md += String(format: "- **峰值读/写**: %.0f / %.0f MB/s | P99 延迟 %.1f ms | 微卡顿 %d 次\n", d.peakSeqReadMBps, d.peakSeqWriteMBps, d.burstLatencyP99Ms, d.stutterCount)
            md += "- **结论**: \(d.verdict)\n"
        case let .scenarios(sc):
            md += "- **综合评分**: \(sc.overallScore)/100 — \(sc.overallVerdict)\n"
            for item in sc.items {
                md += "  - \(item.title): **\(item.primaryMetricValue)** (\(item.passed ? "通过" : "不达标"), 评分 \(item.score)\n"
            }
        }
        return md
    }

    private static func statCSVRow(name: String, qd: Int, s: StatisticsSummary) -> String {
        String(format: "%@,%d,%.2f,%.2f,%.2f,%.2f,%.2f,%@", name, qd, s.median, s.min, s.max, s.mean, s.cvPercent, s.stability.label)
    }

    private static func sanitizedName(_ name: String) -> String {
        let allowed = CharacterSet.alphanumerics.union(CharacterSet(charactersIn: "-_"))
        let cleaned = name.unicodeScalars.map { allowed.contains($0) ? Character($0) : "_" }
        return String(cleaned).prefix(24).description
    }

    private static func timestampToken(_ date: Date) -> String {
        let f = DateFormatter()
        f.dateFormat = "yyyyMMdd_HHmmss"
        return f.string(from: date)
    }
}
