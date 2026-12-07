import SwiftUI

struct OccupancyImpactSection: View {
    @EnvironmentObject private var appState: AppState
    let onExport: (HistoryRecord) -> Void

    @State private var showSafetyConfirm = false
    private let availableCheckpoints: [Double] = [60, 70, 80, 85, 90, 93]

    private var targetMeta: VolumeMetadata {
        appState.storageManager.selectedTarget.metadata
    }

    private var isRunning: Bool {
        appState.activeTask == .occupancy
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            setupCard

            if isRunning, let prog = appState.occupancyProgress {
                liveOccupancyHUD(prog)
            } else {
                Button {
                    showSafetyConfirm = true
                } label: {
                    HStack {
                        Image(systemName: "chart.line.downtrend.xyaxis")
                        Text(appState.isBusy ? "其他任务进行中..." : "开始满盘衰减阶梯模拟")
                            .font(.headline)
                    }
                    .foregroundColor(FGTheme.canvas)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 14)
                    .background(appState.isBusy ? FGTheme.textMuted : FGTheme.readCyan)
                    .cornerRadius(14)
                }
                .disabled(appState.isBusy)
            }

            if let rec = appState.latestOccupancyRecord, case let .occupancy(res) = rec.payload {
                OccupancyResultCard(result: res) {
                    onExport(rec)
                }
            }
        }
        .confirmationDialog(
            "满盘衰减模拟安全确认",
            isPresented: $showSafetyConfirm,
            titleVisibility: .visible
        ) {
            Button("确认开始测试（自动保留安全余量并在结束后清理）") {
                appState.startOccupancyTest()
            }
            Button("取消", role: .cancel) {}
        } message: {
            Text("本测试会临时写入高熵占位数据模拟高磁盘占用，始终强制保留至少 \(targetMeta.isInternal ? "2.0 GB" : "512 MB") 安全余量；无论完成、取消或强退重启均会自动删除所有占位文件。")
        }
    }

    private var setupCard: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text("当前占用状态")
                    .font(.subheadline.weight(.semibold))
                Spacer()
                Text(String(format: "%.1f%% 已用", targetMeta.occupancyPercent))
                    .font(.subheadline.bold().monospacedDigit())
                    .foregroundColor(FGTheme.readCyan)
            }

            Text("原理：先在当前占用率测量基准顺序与 4K 性能，随后逐级写入不可压缩数据提高占用率并重测，绘制真实的“满盘衰减曲线”与性能拐点。")
                .font(.caption)
                .foregroundColor(FGTheme.textSecondary)

            Text("选择目标测试档位（需高于当前占用率）：")
                .font(.caption.weight(.medium))
                .foregroundColor(FGTheme.textPrimary)

            LazyVGrid(columns: [GridItem(.adaptive(minimum: 84), spacing: 8)], spacing: 8) {
                ForEach(availableCheckpoints, id: \.self) { pct in
                    let disabledByCurrent = pct <= targetMeta.occupancyPercent + 2.0
                    let selected = appState.occupancyCheckpoints.contains(pct)
                    Button {
                        if selected {
                            appState.occupancyCheckpoints.remove(pct)
                        } else {
                            appState.occupancyCheckpoints.insert(pct)
                        }
                    } label: {
                        HStack(spacing: 4) {
                            Image(systemName: selected ? "checkmark.square.fill" : "square")
                            Text("\(Int(pct))%")
                                .monospacedDigit()
                        }
                        .font(.caption.weight(.semibold))
                        .foregroundColor(
                            disabledByCurrent ? FGTheme.textMuted : (selected ? FGTheme.canvas : FGTheme.textPrimary)
                        )
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 8)
                        .background(
                            disabledByCurrent ? FGTheme.cardElevated.opacity(0.4) : (selected ? FGTheme.writeEmerald : FGTheme.cardElevated)
                        )
                        .cornerRadius(8)
                    }
                    .disabled(disabledByCurrent || appState.isBusy)
                }
            }
        }
        .fgCard()
    }

    private func liveOccupancyHUD(_ prog: OccupancyProgress) -> some View {
        VStack(spacing: 12) {
            HStack {
                StatusPill(text: prog.stageName, color: FGTheme.readCyan)
                Spacer()
                Text(String(format: "%.1f%%", prog.actualOccupancyPercent))
                    .font(.caption.bold().monospacedDigit())
                    .foregroundColor(FGTheme.amber)
            }

            ProgressView(value: prog.fractionCompleted)
                .tint(FGTheme.readCyan)

            if !prog.completedPoints.isEmpty {
                OccupancyCurveChartView(points: prog.completedPoints)
            }

            Button(role: .destructive) {
                appState.cancelActiveTask()
            } label: {
                Label("停止模拟并立即释放全部占位空间", systemImage: "trash.fill")
                    .font(.subheadline.weight(.semibold))
                    .foregroundColor(.white)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 10)
                    .background(FGTheme.crimson)
                    .cornerRadius(10)
            }
        }
        .fgCard(elevated: true, border: FGTheme.readCyan.opacity(0.4))
    }
}

struct OccupancyResultCard: View {
    let result: OccupancyTestResult
    let onExport: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                Text("满盘衰减模拟曲线与拐点分析")
                    .font(.headline)
                Spacer()
                Button(action: onExport) {
                    Image(systemName: "square.and.arrow.up")
                        .font(.subheadline.weight(.semibold))
                        .foregroundColor(FGTheme.canvas)
                        .padding(8)
                        .background(FGTheme.readCyan)
                        .clipShape(Circle())
                }
            }

            OccupancyCurveChartView(points: result.points)

            HStack(spacing: 10) {
                statBox(
                    title: "衰减拐点",
                    val: result.degradationKneePercent.map { String(format: "%.1f%%", $0) } ?? "未现拐点",
                    color: result.degradationKneePercent != nil ? FGTheme.crimson : FGTheme.writeEmerald
                )
                statBox(
                    title: "顺序写降幅",
                    val: String(format: "-%.1f%%", result.seqWriteDropPercent),
                    color: result.seqWriteDropPercent >= 20 ? FGTheme.amber : FGTheme.readCyan
                )
                statBox(
                    title: "4K写降幅",
                    val: String(format: "-%.1f%%", result.rand4KWriteDropPercent),
                    color: result.rand4KWriteDropPercent >= 20 ? FGTheme.amber : FGTheme.readCyan
                )
            }

            VStack(spacing: 6) {
                ForEach(result.points) { pt in
                    HStack {
                        Text(String(format: "%.1f%%", pt.actualOccupancyPercent))
                            .font(.caption.bold().monospacedDigit())
                            .frame(width: 52, alignment: .leading)
                        if pt.isBaseline {
                            StatusPill(text: "基线", color: FGTheme.readCyan)
                        }
                        Spacer()
                        Text(String(format: "写 %.0f / 读 %.0f MB/s", pt.seqWriteMBps, pt.seqReadMBps))
                            .font(.caption2.monospacedDigit())
                            .foregroundColor(FGTheme.textPrimary)
                        Text(String(format: "4K %.0f IOPS", pt.rand4KWriteIOPS))
                            .font(.caption2.monospacedDigit())
                            .foregroundColor(FGTheme.writeEmerald)
                            .frame(width: 82, alignment: .trailing)
                    }
                    .padding(.vertical, 3)
                }
            }
            .fgCard()

            VStack(alignment: .leading, spacing: 6) {
                Text(result.summary)
                    .font(.caption)
                    .foregroundColor(FGTheme.textPrimary)
                Text(result.recommendation)
                    .font(.caption)
                    .foregroundColor(FGTheme.writeEmerald)
            }
            .fgCard()
        }
    }

    private func statBox(title: String, val: String, color: Color) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(title)
                .font(.caption2)
                .foregroundColor(FGTheme.textSecondary)
            Text(val)
                .font(.subheadline.bold().monospacedDigit())
                .foregroundColor(color)
        }
        .padding(10)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(FGTheme.cardElevated)
        .cornerRadius(12)
    }
}
