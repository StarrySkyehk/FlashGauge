import SwiftUI

struct CompareRecordsView: View {
    let records: [HistoryRecord]
    @Environment(\.dismiss) private var dismiss

    @State private var leftID: UUID?
    @State private var rightID: UUID?

    private var benchmarkRecords: [HistoryRecord] {
        records.filter {
            if case .benchmark = $0.payload { return true }
            if case .stress = $0.payload { return true }
            return false
        }
    }

    private var leftRecord: HistoryRecord? {
        benchmarkRecords.first(where: { $0.id == leftID }) ?? benchmarkRecords.first
    }

    private var rightRecord: HistoryRecord? {
        benchmarkRecords.first(where: { $0.id == rightID }) ?? (benchmarkRecords.count > 1 ? benchmarkRecords[1] : benchmarkRecords.first)
    }

    var body: some View {
        NavigationStack {
            ZStack {
                FGTheme.canvas.ignoresSafeArea()
                ScrollView {
                    VStack(spacing: 14) {
                        if benchmarkRecords.count < 2 {
                            Text("至少需要 2 条“基准测速”或“压力测试”记录才可进行指标对比。")
                                .font(.caption)
                                .foregroundColor(FGTheme.textSecondary)
                                .fgCard()
                        } else {
                            selectorRow
                            if let left = leftRecord, let right = rightRecord {
                                comparisonTable(baseline: right, current: left)
                            }
                        }
                    }
                    .padding()
                }
            }
            .navigationTitle("历史性能对比")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("关闭") { dismiss() }
                }
            }
            .onAppear {
                if leftID == nil { leftID = benchmarkRecords.first?.id }
                if rightID == nil && benchmarkRecords.count > 1 { rightID = benchmarkRecords[1].id }
            }
        }
        .preferredColorScheme(.dark)
    }

    private var selectorRow: some View {
        VStack(spacing: 10) {
            HStack {
                Text("当前/目标 (A)")
                    .font(.caption.weight(.semibold))
                    .foregroundColor(FGTheme.readCyan)
                Spacer()
                Picker("A", selection: Binding(
                    get: { leftID ?? benchmarkRecords.first?.id ?? UUID() },
                    set: { leftID = $0 }
                )) {
                    ForEach(benchmarkRecords) { rec in
                        Text("\(rec.targetName) · \(FGFormat.dateShort(rec.timestamp))").tag(rec.id)
                    }
                }
            }
            Divider().background(FGTheme.border)
            HStack {
                Text("参照基线 (B)")
                    .font(.caption.weight(.semibold))
                    .foregroundColor(FGTheme.amber)
                Spacer()
                Picker("B", selection: Binding(
                    get: { rightID ?? benchmarkRecords.last?.id ?? UUID() },
                    set: { rightID = $0 }
                )) {
                    ForEach(benchmarkRecords) { rec in
                        Text("\(rec.targetName) · \(FGFormat.dateShort(rec.timestamp))").tag(rec.id)
                    }
                }
            }
        }
        .fgCard()
    }

    @ViewBuilder
    private func comparisonTable(baseline: HistoryRecord, current: HistoryRecord) -> some View {
        VStack(spacing: 10) {
            compareMetricRow(
                label: "空间占用率",
                valA: String(format: "%.1f%%", current.deviceSnapshot.occupancyPercent),
                valB: String(format: "%.1f%%", baseline.deviceSnapshot.occupancyPercent),
                deltaPercent: nil
            )

            if case let .benchmark(bA) = current.payload, case let .benchmark(bB) = baseline.payload {
                if let srA = bA.seqRead?.median, let srB = bB.seqRead?.median {
                    compareMetricRow(
                        label: "顺序读取中位数",
                        valA: FGFormat.mbps(srA),
                        valB: FGFormat.mbps(srB),
                        deltaPercent: pctDelta(current: srA, base: srB)
                    )
                }
                if let swA = bA.seqWrite?.median, let swB = bB.seqWrite?.median {
                    compareMetricRow(
                        label: "顺序写入中位数",
                        valA: FGFormat.mbps(swA),
                        valB: FGFormat.mbps(swB),
                        deltaPercent: pctDelta(current: swA, base: swB)
                    )
                }
                if let rA = (bA.random4KReadHighQD ?? bA.random4KReadQ1)?.iops.median,
                   let rB = (bB.random4KReadHighQD ?? bB.random4KReadQ1)?.iops.median {
                    compareMetricRow(
                        label: "随机 4K 读取",
                        valA: FGFormat.iopsFull(rA),
                        valB: FGFormat.iopsFull(rB),
                        deltaPercent: pctDelta(current: rA, base: rB)
                    )
                }
                if let wA = (bA.random4KWriteHighQD ?? bA.random4KWriteQ1)?.iops.median,
                   let wB = (bB.random4KWriteHighQD ?? bB.random4KWriteQ1)?.iops.median {
                    compareMetricRow(
                        label: "随机 4K 写入",
                        valA: FGFormat.iopsFull(wA),
                        valB: FGFormat.iopsFull(wB),
                        deltaPercent: pctDelta(current: wA, base: wB)
                    )
                }
            } else if case let .stress(sA) = current.payload, case let .stress(sB) = baseline.payload {
                compareMetricRow(
                    label: "缓内峰值速度",
                    valA: FGFormat.mbps(sA.slcAnalysis.slcSpeedMBps),
                    valB: FGFormat.mbps(sB.slcAnalysis.slcSpeedMBps),
                    deltaPercent: pctDelta(current: sA.slcAnalysis.slcSpeedMBps, base: sB.slcAnalysis.slcSpeedMBps)
                )
                compareMetricRow(
                    label: "缓外真实直写",
                    valA: FGFormat.mbps(sA.slcAnalysis.postCacheSpeedMBps),
                    valB: FGFormat.mbps(sB.slcAnalysis.postCacheSpeedMBps),
                    deltaPercent: pctDelta(current: sA.slcAnalysis.postCacheSpeedMBps, base: sB.slcAnalysis.postCacheSpeedMBps)
                )
            } else {
                Text("A 与 B 属于不同测试类型，请选择同为“基准测速”或同为“压力测试”的记录进行详细对比。")
                    .font(.caption)
                    .foregroundColor(FGTheme.amber)
                    .fgCard()
            }
        }
    }

    private func pctDelta(current: Double, base: Double) -> Double? {
        guard base > 0 else { return nil }
        return (current - base) / base * 100.0
    }

    private func compareMetricRow(label: String, valA: String, valB: String, deltaPercent: Double?) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                Text(label)
                    .font(.caption.weight(.semibold))
                    .foregroundColor(FGTheme.textSecondary)
                Spacer()
                if let delta = deltaPercent {
                    let pos = delta >= 0
                    StatusPill(
                        text: String(format: "%@%.1f%%", pos ? "+" : "", delta),
                        color: pos ? FGTheme.writeEmerald : FGTheme.crimson
                    )
                }
            }
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text("A (当前)")
                        .font(.caption2)
                        .foregroundColor(FGTheme.readCyan)
                    Text(valA)
                        .font(.subheadline.bold().monospacedDigit())
                }
                Spacer()
                VStack(alignment: .trailing, spacing: 2) {
                    Text("B (基线)")
                        .font(.caption2)
                        .foregroundColor(FGTheme.amber)
                    Text(valB)
                        .font(.subheadline.bold().monospacedDigit())
                }
            }
        }
        .fgCard()
    }
}
