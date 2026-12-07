import SwiftUI

struct MetricGaugeView: View {
    let value: Double
    let maxReference: Double
    let unit: String
    let label: String
    let tint: Color

    private var normalized: Double {
        guard maxReference > 0 else { return 0 }
        return min(max(value / maxReference, 0), 1.0)
    }

    var body: some View {
        ZStack {
            Circle()
                .trim(from: 0.14, to: 0.86)
                .stroke(
                    FGTheme.border,
                    style: StrokeStyle(lineWidth: 14, lineCap: .round)
                )
                .rotationEffect(.degrees(90))

            Circle()
                .trim(from: 0.14, to: 0.14 + 0.72 * normalized)
                .stroke(
                    AngularGradient(
                        colors: [tint.opacity(0.6), tint],
                        center: .center
                    ),
                    style: StrokeStyle(lineWidth: 14, lineCap: .round)
                )
                .rotationEffect(.degrees(90))
                .animation(.easeOut(duration: 0.25), value: normalized)

            VStack(spacing: 4) {
                Text(label)
                    .font(.caption.weight(.medium))
                    .foregroundColor(FGTheme.textSecondary)
                Text(value >= 1000 ? String(format: "%.0f", value) : String(format: "%.1f", value))
                    .font(.system(size: 36, weight: .bold, design: .rounded).monospacedDigit())
                    .foregroundColor(FGTheme.textPrimary)
                Text(unit)
                    .font(.caption.weight(.semibold))
                    .foregroundColor(tint)
            }
        }
        .frame(width: 190, height: 190)
    }
}

struct StatSummaryTile: View {
    let title: String
    let summary: StatisticsSummary
    let tint: Color

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text(title)
                    .font(.caption.weight(.semibold))
                    .foregroundColor(FGTheme.textSecondary)
                Spacer()
                StatusPill(
                    text: "\(summary.stability.label) · CV \(String(format: "%.1f%%", summary.cvPercent))",
                    color: FGTheme.stabilityColor(summary.stability)
                )
            }

            HStack(alignment: .firstTextBaseline, spacing: 4) {
                Text(FGFormat.mbpsNumber(summary.median))
                    .font(.system(size: 28, weight: .bold, design: .rounded).monospacedDigit())
                    .foregroundColor(tint)
                Text("MB/s (中位数)")
                    .font(.caption)
                    .foregroundColor(FGTheme.textSecondary)
            }

            HStack(spacing: 12) {
                miniField(label: "最小", value: FGFormat.mbpsNumber(summary.min))
                miniField(label: "最大", value: FGFormat.mbpsNumber(summary.max))
                miniField(label: "均值", value: FGFormat.mbpsNumber(summary.mean))
                miniField(label: "轮次", value: "\(summary.samples.count)")
            }
        }
        .fgCard()
    }

    private func miniField(label: String, value: String) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(label)
                .font(.caption2)
                .foregroundColor(FGTheme.textMuted)
            Text(value)
                .font(.caption.weight(.semibold).monospacedDigit())
                .foregroundColor(FGTheme.textPrimary)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

struct Random4KTile: View {
    let title: String
    let metric: Random4KMetric
    let tint: Color

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text(title)
                    .font(.caption.weight(.semibold))
                    .foregroundColor(FGTheme.textSecondary)
                Spacer()
                StatusPill(
                    text: "Q\(metric.queueDepth) · \(metric.iops.stability.label)",
                    color: FGTheme.stabilityColor(metric.iops.stability)
                )
            }

            HStack(alignment: .firstTextBaseline) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(FGFormat.iopsFull(metric.iops.median))
                        .font(.title3.bold().monospacedDigit())
                        .foregroundColor(tint)
                    Text(String(format: "%.2f MB/s", metric.mbps.median))
                        .font(.caption.weight(.semibold).monospacedDigit())
                        .foregroundColor(FGTheme.textPrimary)
                }
                Spacer()
                VStack(alignment: .trailing, spacing: 2) {
                    Text("中位延迟 \(FGFormat.latencyUs(metric.latency.p50Us))")
                        .font(.caption2.monospacedDigit())
                        .foregroundColor(FGTheme.textSecondary)
                    Text("P99 \(FGFormat.latencyUs(metric.latency.p99Us))")
                        .font(.caption2.monospacedDigit())
                        .foregroundColor(FGTheme.amber)
                }
            }

            HStack(spacing: 12) {
                Text("Min \(FGFormat.iops(metric.iops.min))")
                Text("Max \(FGFormat.iops(metric.iops.max))")
                Text(String(format: "CV %.1f%%", metric.iops.cvPercent))
            }
            .font(.caption2.monospacedDigit())
            .foregroundColor(FGTheme.textMuted)
        }
        .fgCard()
    }
}
