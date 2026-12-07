import SwiftUI

struct SustainedWriteSection: View {
    @EnvironmentObject private var appState: AppState
    let onExport: (HistoryRecord) -> Void

    private var isRunning: Bool { appState.activeTask == .stress }

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            configCard

            if isRunning, let prog = appState.stressProgress {
                liveStressHUD(prog)
            } else {
                Button {
                    appState.startStressTest()
                } label: {
                    HStack {
                        Image(systemName: "flame.fill")
                        Text(appState.isBusy ? "其他任务进行中..." : "开始 \(Int(appState.stressConfig.targetSizeGB)) GB 持续写入探测")
                            .font(.headline)
                    }
                    .foregroundColor(FGTheme.canvas)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 14)
                    .background(appState.isBusy ? FGTheme.textMuted : FGTheme.amber)
                    .cornerRadius(14)
                }
                .disabled(appState.isBusy)
            }

            if let rec = appState.latestStressRecord, case let .stress(res) = rec.payload {
                StressResultCard(record: rec, result: res) {
                    onExport(rec)
                }
            }
        }
    }

    private var configCard: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                Text("持续写入目标总量")
                    .font(.subheadline.weight(.semibold))
                Spacer()
                Text(String(format: "%.0f GB", appState.stressConfig.targetSizeGB))
                    .font(.headline.monospacedDigit())
                    .foregroundColor(FGTheme.amber)
            }

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(StressConfig.targetPresetsGB, id: \.self) { gb in
                        let selected = Int(appState.stressConfig.targetSizeGB) == Int(gb)
                        Button {
                            appState.stressConfig.targetSizeGB = gb
                        } label: {
                            Text("\(Int(gb)) GB")
                                .font(.caption.weight(.semibold).monospacedDigit())
                                .foregroundColor(selected ? FGTheme.canvas : FGTheme.textPrimary)
                                .padding(.horizontal, 11)
                                .padding(.vertical, 6)
                                .background(selected ? FGTheme.amber : FGTheme.cardElevated)
                                .cornerRadius(8)
                        }
                        .disabled(appState.isBusy)
                    }
                }
            }

            Slider(value: $appState.stressConfig.targetSizeGB, in: 2...100, step: 1)
                .tint(FGTheme.amber)
                .disabled(appState.isBusy)

            HStack {
                Text("单次写入块大小")
                    .font(.caption)
                    .foregroundColor(FGTheme.textSecondary)
                Spacer()
                Picker("块大小", selection: $appState.stressConfig.blockSizeMB) {
                    ForEach(StressConfig.blockSizeOptionsMB, id: \.self) { mb in
                        Text("\(mb) MB").tag(mb)
                    }
                }
                .pickerStyle(.menu)
                .disabled(appState.isBusy)
            }

            Toggle("滚动窗口耐力模式（空间不足时循环覆盖）", isOn: $appState.stressConfig.rollingWindowMode)
                .font(.caption)
                .disabled(appState.isBusy)

            if appState.stressConfig.rollingWindowMode {
                HStack {
                    Text("保留窗口大小：\(Int(appState.stressConfig.rollingWindowGB)) GB")
                        .font(.caption2)
                        .foregroundColor(FGTheme.textSecondary)
                    Spacer()
                }
                Slider(value: $appState.stressConfig.rollingWindowGB, in: 2...16, step: 1)
                    .tint(FGTheme.readCyan)
                    .disabled(appState.isBusy)
            } else {
                Text("全分配模式会保留分片直至测试结束，确保迫使新块写入以精准触发 SLC 缓存耗尽拐点；超出可用空间时将自动安全截断。")
                    .font(.caption2)
                    .foregroundColor(FGTheme.textMuted)
            }

            Toggle("热状态达到严重告警 (Critical) 时自动安全停止", isOn: $appState.stressConfig.pauseOnCriticalThermal)
                .font(.caption)
                .disabled(appState.isBusy)
        }
        .fgCard()
    }

    private func liveStressHUD(_ prog: StressProgress) -> some View {
        VStack(spacing: 12) {
            HStack {
                StatusPill(text: prog.statusMessage, color: FGTheme.amber)
                Spacer()
                StatusPill(text: "热状态 L\(prog.thermalLevel)", color: FGTheme.thermalColor(prog.thermalLevel))
            }

            HStack(spacing: 12) {
                VStack(alignment: .leading) {
                    Text("瞬时速度")
                        .font(.caption2)
                        .foregroundColor(FGTheme.textSecondary)
                    Text(FGFormat.mbps(prog.instantMBps))
                        .font(.title3.bold().monospacedDigit())
                        .foregroundColor(FGTheme.readCyan)
                }
                Spacer()
                VStack(alignment: .center) {
                    Text("累计均速")
                        .font(.caption2)
                        .foregroundColor(FGTheme.textSecondary)
                    Text(FGFormat.mbps(prog.rollingAvgMBps))
                        .font(.title3.bold().monospacedDigit())
                        .foregroundColor(FGTheme.writeEmerald)
                }
                Spacer()
                VStack(alignment: .trailing) {
                    Text("已写入")
                        .font(.caption2)
                        .foregroundColor(FGTheme.textSecondary)
                    Text(String(format: "%.2f / %.1f GB", prog.writtenGB, prog.targetGB))
                        .font(.subheadline.bold().monospacedDigit())
                        .foregroundColor(FGTheme.textPrimary)
                }
            }

            ProgressView(value: min(1.0, prog.writtenGB / max(prog.targetGB, 0.1)))
                .tint(FGTheme.amber)

            SLCCurveChartView(samples: prog.samples, analysis: nil, height: 185)

            Button(role: .destructive) {
                appState.cancelActiveTask()
            } label: {
                Label("立即终止并删除临时分片", systemImage: "stop.fill")
                    .font(.subheadline.weight(.semibold))
                    .foregroundColor(.white)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 10)
                    .background(FGTheme.crimson)
                    .cornerRadius(10)
            }
        }
        .fgCard(elevated: true, border: FGTheme.amber.opacity(0.45))
    }
}

struct StressResultCard: View {
    let record: HistoryRecord
    let result: StressTestResult
    let onExport: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text("SLC 缓存耗尽与缓外真实速度报告")
                        .font(.headline)
                    Text(String(format: "共写入 %.2f GB · 用时 %@ · 峰值热状态 L%d", result.totalWrittenGB, FGFormat.duration(result.durationSeconds), result.peakThermalLevel))
                        .font(.caption2.monospacedDigit())
                        .foregroundColor(FGTheme.textSecondary)
                }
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

            SLCCurveChartView(samples: result.samples, analysis: result.slcAnalysis, height: 220)

            HStack(spacing: 10) {
                metricTile(
                    title: "缓内峰值速度",
                    value: FGFormat.mbps(result.slcAnalysis.slcSpeedMBps),
                    color: FGTheme.writeEmerald
                )
                metricTile(
                    title: "缓外真实直写",
                    value: FGFormat.mbps(result.slcAnalysis.postCacheSpeedMBps),
                    color: result.slcAnalysis.exhaustionDetected ? FGTheme.amber : FGTheme.readCyan
                )
                metricTile(
                    title: "缓存耗尽点",
                    value: result.slcAnalysis.exhaustionPointGB.map { String(format: "%.2f GB", $0) } ?? "未触发",
                    color: result.slcAnalysis.exhaustionDetected ? FGTheme.crimson : FGTheme.textSecondary
                )
            }

            VStack(alignment: .leading, spacing: 6) {
                HStack {
                    StatusPill(
                        text: result.slcAnalysis.exhaustionDetected
                            ? String(format: "跌落幅度 %.1f%%", result.slcAnalysis.dropPercent)
                            : "全程稳态",
                        color: result.slcAnalysis.exhaustionDetected ? FGTheme.amber : FGTheme.writeEmerald
                    )
                    if result.slcAnalysis.thermalConfounderDetected {
                        StatusPill(text: "含温升叠加密集", color: FGTheme.crimson)
                    }
                    if result.stoppedForThermal {
                        StatusPill(text: "热保护提前结束", color: FGTheme.crimson)
                    }
                }
                Text(result.slcAnalysis.summary)
                    .font(.caption)
                    .foregroundColor(FGTheme.textPrimary)
                Text(result.slcAnalysis.recommendation)
                    .font(.caption)
                    .foregroundColor(FGTheme.textSecondary)
            }
            .fgCard()

            // Quick integrated NAND verdict banner
            HStack {
                VStack(alignment: .leading, spacing: 3) {
                    Text("关联颗粒意识推断")
                        .font(.caption2)
                        .foregroundColor(FGTheme.textSecondary)
                    Text(result.nandReport.inferredType.displayName)
                        .font(.subheadline.bold())
                        .foregroundColor(FGTheme.nandColor(result.nandReport.inferredType))
                }
                Spacer()
                StatusPill(
                    text: "置信度 \(result.nandReport.confidencePercent)%",
                    color: FGTheme.nandColor(result.nandReport.inferredType)
                )
            }
            .fgCard(elevated: true)
        }
    }

    private func metricTile(title: String, value: String, color: Color) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(title)
                .font(.caption2)
                .foregroundColor(FGTheme.textSecondary)
            Text(value)
                .font(.subheadline.bold().monospacedDigit())
                .foregroundColor(color)
                .lineLimit(1)
                .minimumScaleFactor(0.8)
        }
        .padding(10)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(FGTheme.cardElevated)
        .cornerRadius(12)
    }
}
