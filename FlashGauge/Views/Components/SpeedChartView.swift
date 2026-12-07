import Charts
import SwiftUI

struct LiveSpeedChartView: View {
    let samples: [SpeedSample]
    let tint: Color
    var height: CGFloat = 170

    var body: some View {
        if samples.isEmpty {
            VStack(spacing: 6) {
                Image(systemName: "waveform.path.ecg")
                    .font(.title2)
                    .foregroundColor(FGTheme.textMuted)
                Text("等待采样数据...")
                    .font(.caption)
                    .foregroundColor(FGTheme.textMuted)
            }
            .frame(maxWidth: .infinity)
            .frame(height: height)
        } else {
            Chart {
                ForEach(samples) { sample in
                    AreaMark(
                        x: .value("时间 (s)", sample.elapsedSeconds),
                        y: .value("速度 (MB/s)", sample.instantMBps)
                    )
                    .foregroundStyle(
                        LinearGradient(
                            colors: [tint.opacity(0.32), tint.opacity(0.02)],
                            startPoint: .top,
                            endPoint: .bottom
                        )
                    )

                    LineMark(
                        x: .value("时间 (s)", sample.elapsedSeconds),
                        y: .value("速度 (MB/s)", sample.instantMBps)
                    )
                    .foregroundStyle(tint)
                    .lineStyle(StrokeStyle(lineWidth: 2))
                }
            }
            .chartYAxis {
                AxisMarks(position: .leading) { val in
                    AxisGridLine(stroke: StrokeStyle(lineWidth: 0.5, dash: [3, 3]))
                        .foregroundStyle(FGTheme.border)
                    AxisValueLabel {
                        if let v = val.as(Double.self) {
                            Text("\(Int(v))")
                                .font(.caption2.monospacedDigit())
                                .foregroundColor(FGTheme.textSecondary)
                        }
                    }
                }
            }
            .chartXAxis {
                AxisMarks { val in
                    AxisValueLabel {
                        if let v = val.as(Double.self) {
                            Text(String(format: "%.0fs", v))
                                .font(.caption2.monospacedDigit())
                                .foregroundColor(FGTheme.textMuted)
                        }
                    }
                }
            }
            .frame(height: height)
        }
    }
}

struct SLCCurveChartView: View {
    let samples: [SpeedSample]
    let analysis: SLCCacheAnalysis?
    var height: CGFloat = 220

    var body: some View {
        if samples.isEmpty {
            Text("暂无写入曲线数据")
                .font(.caption)
                .foregroundColor(FGTheme.textMuted)
                .frame(maxWidth: .infinity)
                .frame(height: height)
        } else {
            let maxY = max((samples.map(\.instantMBps).max() ?? 100) * 1.15, 50)
            Chart {
                if let analysis, analysis.exhaustionDetected, let splitGB = analysis.exhaustionPointGB {
                    let maxGB = samples.last?.writtenGB ?? splitGB
                    RectangleMark(
                        xStart: .value("Start", 0),
                        xEnd: .value("Split", splitGB),
                        yStart: .value("MinY", 0),
                        yEnd: .value("MaxY", maxY)
                    )
                    .foregroundStyle(FGTheme.writeEmerald.opacity(0.08))

                    RectangleMark(
                        xStart: .value("Split", splitGB),
                        xEnd: .value("End", max(splitGB, maxGB)),
                        yStart: .value("MinY", 0),
                        yEnd: .value("MaxY", maxY)
                    )
                    .foregroundStyle(FGTheme.amber.opacity(0.08))

                    RuleMark(x: .value("SLC耗尽", splitGB))
                        .foregroundStyle(FGTheme.crimson)
                        .lineStyle(StrokeStyle(lineWidth: 1.5, dash: [5, 4]))
                        .annotation(position: .top, alignment: .leading) {
                            Text(String(format: "SLC耗尽 %.2fGB", splitGB))
                                .font(.caption2.bold())
                                .foregroundColor(FGTheme.crimson)
                                .padding(.horizontal, 6)
                                .padding(.vertical, 2)
                                .background(FGTheme.canvas.opacity(0.9))
                                .cornerRadius(4)
                        }
                }

                ForEach(samples) { sample in
                    LineMark(
                        x: .value("写入量 (GB)", sample.writtenGB),
                        y: .value("瞬时速度", sample.instantMBps)
                    )
                    .foregroundStyle(FGTheme.readCyan)
                    .lineStyle(StrokeStyle(lineWidth: 1.8))

                    LineMark(
                        x: .value("写入量 (GB)", sample.writtenGB),
                        y: .value("累计均速", sample.rollingAvgMBps)
                    )
                    .foregroundStyle(FGTheme.writeEmerald.opacity(0.75))
                    .lineStyle(StrokeStyle(lineWidth: 1.2, dash: [4, 3]))
                }
            }
            .chartYScale(domain: 0...maxY)
            .chartYAxis {
                AxisMarks(position: .leading) { val in
                    AxisGridLine(stroke: StrokeStyle(lineWidth: 0.5, dash: [3, 3]))
                        .foregroundStyle(FGTheme.border)
                    AxisValueLabel {
                        if let v = val.as(Double.self) {
                            Text("\(Int(v))")
                                .font(.caption2.monospacedDigit())
                                .foregroundColor(FGTheme.textSecondary)
                        }
                    }
                }
            }
            .chartXAxis {
                AxisMarks { val in
                    AxisGridLine(stroke: StrokeStyle(lineWidth: 0.5))
                        .foregroundStyle(FGTheme.border.opacity(0.4))
                    AxisValueLabel {
                        if let v = val.as(Double.self) {
                            Text(String(format: "%.1fG", v))
                                .font(.caption2.monospacedDigit())
                                .foregroundColor(FGTheme.textSecondary)
                        }
                    }
                }
            }
            .frame(height: height)
        }
    }
}

struct RoundComparisonChartView: View {
    let label: String
    let summary: StatisticsSummary
    let tint: Color

    private struct RoundPoint: Identifiable {
        let id: Int
        let roundTitle: String
        let value: Double
    }

    private var points: [RoundPoint] {
        summary.samples.enumerated().map { idx, val in
            RoundPoint(id: idx + 1, roundTitle: "R\(idx + 1)", value: val)
        }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                Text("\(label) 分轮分布")
                    .font(.caption.weight(.semibold))
                    .foregroundColor(FGTheme.textSecondary)
                Spacer()
                Text("虚线 = 中位数 \(FGFormat.mbpsNumber(summary.median))")
                    .font(.caption2)
                    .foregroundColor(tint)
            }

            Chart {
                ForEach(points) { pt in
                    BarMark(
                        x: .value("轮次", pt.roundTitle),
                        y: .value("数值", pt.value)
                    )
                    .foregroundStyle(tint.gradient)
                    .cornerRadius(4)
                }

                RuleMark(y: .value("中位数", summary.median))
                    .foregroundStyle(FGTheme.amber)
                    .lineStyle(StrokeStyle(lineWidth: 1.5, dash: [4, 3]))
            }
            .chartYAxis {
                AxisMarks(position: .leading) { val in
                    AxisGridLine(stroke: StrokeStyle(lineWidth: 0.5, dash: [3, 3]))
                        .foregroundStyle(FGTheme.border)
                    AxisValueLabel {
                        if let v = val.as(Double.self) {
                            Text("\(Int(v))")
                                .font(.caption2.monospacedDigit())
                                .foregroundColor(FGTheme.textSecondary)
                        }
                    }
                }
            }
            .frame(height: 140)
        }
        .fgCard()
    }
}

struct OccupancyCurveChartView: View {
    let points: [OccupancyPoint]

    var body: some View {
        Chart {
            ForEach(points) { pt in
                LineMark(
                    x: .value("空间占用率 (%)", pt.actualOccupancyPercent),
                    y: .value("顺序写入 (MB/s)", pt.seqWriteMBps)
                )
                .foregroundStyle(FGTheme.writeEmerald)
                .lineStyle(StrokeStyle(lineWidth: 2.5))
                .symbol(Circle())

                PointMark(
                    x: .value("空间占用率 (%)", pt.actualOccupancyPercent),
                    y: .value("顺序写入 (MB/s)", pt.seqWriteMBps)
                )
                .foregroundStyle(FGTheme.writeEmerald)

                LineMark(
                    x: .value("空间占用率 (%)", pt.actualOccupancyPercent),
                    y: .value("顺序读取 (MB/s)", pt.seqReadMBps)
                )
                .foregroundStyle(FGTheme.readCyan)
                .lineStyle(StrokeStyle(lineWidth: 2.0, dash: [5, 3]))
            }
        }
        .chartXScale(domain: 0...100)
        .chartYAxis {
            AxisMarks(position: .leading) { val in
                AxisGridLine(stroke: StrokeStyle(lineWidth: 0.5, dash: [3, 3]))
                    .foregroundStyle(FGTheme.border)
                AxisValueLabel {
                    if let v = val.as(Double.self) {
                        Text("\(Int(v))")
                            .font(.caption2.monospacedDigit())
                            .foregroundColor(FGTheme.textSecondary)
                    }
                }
            }
        }
        .chartXAxis {
            AxisMarks { val in
                AxisValueLabel {
                    if let v = val.as(Double.self) {
                        Text("\(Int(v))%")
                            .font(.caption2.monospacedDigit())
                            .foregroundColor(FGTheme.textSecondary)
                    }
                }
            }
        }
        .frame(height: 200)
    }
}

struct BurstJitterChartView: View {
    let samples: [SpeedSample]

    var body: some View {
        Chart {
            ForEach(Array(samples.enumerated()), id: \.offset) { idx, item in
                BarMark(
                    x: .value("突发序号", idx + 1),
                    y: .value("延迟 (ms)", item.latencyMs)
                )
                .foregroundStyle(item.latencyMs > 20 ? FGTheme.crimson : FGTheme.readCyan)
            }
        }
        .chartYAxis {
            AxisMarks(position: .leading) { val in
                AxisGridLine(stroke: StrokeStyle(lineWidth: 0.5, dash: [3, 3]))
                    .foregroundStyle(FGTheme.border)
                AxisValueLabel {
                    if let v = val.as(Double.self) {
                        Text(String(format: "%.0fms", v))
                            .font(.caption2.monospacedDigit())
                            .foregroundColor(FGTheme.textSecondary)
                    }
                }
            }
        }
        .frame(height: 150)
    }
}
