import SwiftUI

struct ConnectionDiagnosticsView: View {
    @EnvironmentObject private var appState: AppState
    @State private var showPicker = false
    @State private var exportRecord: HistoryRecord?

    private var target: StorageTarget { appState.storageManager.selectedTarget }
    private var hostPort: HostUSBPortSpec { DeviceInfoService.hostUSBPortSpec() }
    private var isRunning: Bool { appState.activeTask == .diagnostics }

    var body: some View {
        NavigationStack {
            ZStack {
                FGTheme.canvas.ignoresSafeArea()
                ScrollView {
                    VStack(spacing: 14) {
                        StorageTargetBar(
                            storageManager: appState.storageManager,
                            isBusy: appState.isBusy
                        )

                        hostAndMountCard

                        if isRunning, let prog = appState.diagnosticsProgress {
                            liveDiagHUD(prog)
                        } else {
                            Button {
                                appState.startConnectionDiagnostics()
                            } label: {
                                HStack {
                                    Image(systemName: "stethoscope")
                                    Text(appState.isBusy ? "其他任务进行中..." : "开始外设连接质量诊断")
                                        .font(.headline)
                                }
                                .foregroundColor(FGTheme.canvas)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 14)
                                .background(appState.isBusy ? FGTheme.textMuted : FGTheme.writeEmerald)
                                .cornerRadius(14)
                            }
                            .disabled(appState.isBusy)
                        }

                        if let rec = appState.latestDiagnosticsRecord,
                           case let .diagnostics(res) = rec.payload {
                            DiagnosticsResultSection(result: res) {
                                exportRecord = rec
                            }
                        }
                    }
                    .padding()
                }
            }
            .navigationTitle("外接存储连接诊断")
            .navigationBarTitleDisplayMode(.inline)
            .sheet(isPresented: $showPicker) {
                DocumentPickerView { url in
                    _ = appState.storageManager.addExternalFolder(url)
                }
            }
            .sheet(item: $exportRecord) { rec in
                ExportReportSheet(record: rec)
            }
        }
    }

    private var hostAndMountCard: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text("主机端接口规格")
                        .font(.caption2)
                        .foregroundColor(FGTheme.textSecondary)
                    Text("\(DeviceInfoService.friendlyDeviceName()) · \(hostPort.displayName)")
                        .font(.caption.weight(.semibold))
                        .foregroundColor(FGTheme.readCyan)
                }
                Spacer()
                if !target.isExternal {
                    Button {
                        showPicker = true
                    } label: {
                        Text("挂载 U盘/SSD")
                            .font(.caption.weight(.semibold))
                            .foregroundColor(FGTheme.canvas)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 6)
                            .background(FGTheme.writeEmerald)
                            .cornerRadius(8)
                    }
                    .disabled(appState.isBusy)
                }
            }

            if !target.isExternal {
                Text("提示：当前选中的是机身内置存储。连接 USB-C / Lightning 读卡器或外置 SSD 后，点击右上角“挂载 U盘/SSD”并从“浏览”列表选中外置卷根目录即可诊断线缆降速、供电卡顿与文件系统。")
                    .font(.caption2)
                    .foregroundColor(FGTheme.amber)
            } else {
                HStack(spacing: 12) {
                    infoTag("文件系统", target.metadata.fileSystemType)
                    infoTag("最大单文件", target.metadata.isFAT32Limited ? "4 GB 上限" : "无 4GB 限制")
                    infoTag("写入权限", target.metadata.isReadOnly ? "只读" : "可读写")
                }
            }
        }
        .fgCard()
    }

    private func infoTag(_ label: String, _ val: String) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(label)
                .font(.caption2)
                .foregroundColor(FGTheme.textMuted)
            Text(val)
                .font(.caption.weight(.semibold))
                .foregroundColor(FGTheme.textPrimary)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private func liveDiagHUD(_ prog: DiagnosticsProgress) -> some View {
        VStack(spacing: 12) {
            HStack {
                StatusPill(text: prog.stepName, color: FGTheme.writeEmerald)
                Spacer()
                if prog.liveMBps > 0 {
                    Text(FGFormat.mbps(prog.liveMBps))
                        .font(.subheadline.bold().monospacedDigit())
                        .foregroundColor(FGTheme.readCyan)
                }
            }
            ProgressView(value: prog.fractionCompleted)
                .tint(FGTheme.writeEmerald)
            Button(role: .destructive) {
                appState.cancelActiveTask()
            } label: {
                Text("终止诊断")
                    .font(.caption.weight(.semibold))
                    .foregroundColor(.white)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 8)
                    .background(FGTheme.crimson)
                    .cornerRadius(8)
            }
        }
        .fgCard(elevated: true)
    }
}

struct DiagnosticsResultSection: View {
    let result: ConnectionDiagnosisResult
    let onExport: () -> Void

    private var scoreColor: Color {
        if result.healthScore >= 85 { return FGTheme.writeEmerald }
        if result.healthScore >= 65 { return FGTheme.amber }
        return FGTheme.crimson
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            // Health Score & Negotiated Tier
            HStack(spacing: 14) {
                ZStack {
                    Circle()
                        .stroke(FGTheme.border, lineWidth: 8)
                    Circle()
                        .trim(from: 0, to: CGFloat(result.healthScore) / 100.0)
                        .stroke(scoreColor, style: StrokeStyle(lineWidth: 8, lineCap: .round))
                        .rotationEffect(.degrees(-90))
                    VStack(spacing: 0) {
                        Text("\(result.healthScore)")
                            .font(.title2.bold().monospacedDigit())
                            .foregroundColor(scoreColor)
                        Text("健康分")
                            .font(.caption2)
                            .foregroundColor(FGTheme.textSecondary)
                    }
                }
                .frame(width: 76, height: 76)

                VStack(alignment: .leading, spacing: 4) {
                    HStack {
                        StatusPill(text: result.estimatedTier.shortName, color: scoreColor)
                        Spacer()
                        Button(action: onExport) {
                            Image(systemName: "square.and.arrow.up")
                                .font(.caption.weight(.semibold))
                                .foregroundColor(FGTheme.readCyan)
                        }
                    }
                    Text(result.estimatedTier.displayName)
                        .font(.subheadline.bold())
                        .foregroundColor(FGTheme.textPrimary)
                    Text(String(format: "峰值 读 %.0f / 写 %.0f MB/s", result.peakSeqReadMBps, result.peakSeqWriteMBps))
                        .font(.caption.monospacedDigit())
                        .foregroundColor(FGTheme.readCyan)
                }
            }
            .fgCard(elevated: true, border: scoreColor.opacity(0.45))

            if result.cableBottleneckSuspected || result.hostPortBottleneck {
                HStack(alignment: .top, spacing: 10) {
                    Image(systemName: "exclamationmark.triangle.fill")
                        .foregroundColor(FGTheme.amber)
                    VStack(alignment: .leading, spacing: 3) {
                        Text(result.cableBottleneckSuspected ? "检测到线缆 / 扩展坞降速瓶颈" : "受限于本机接口总线标准")
                            .font(.caption.bold())
                            .foregroundColor(FGTheme.amber)
                        Text(result.verdict)
                            .font(.caption)
                            .foregroundColor(FGTheme.textPrimary)
                    }
                }
                .fgCard(border: FGTheme.amber.opacity(0.5))
            } else {
                Text(result.verdict)
                    .font(.caption)
                    .foregroundColor(FGTheme.textPrimary)
                    .fgCard()
            }

            // Jitter Chart
            if !result.burstSamples.isEmpty {
                VStack(alignment: .leading, spacing: 8) {
                    HStack {
                        Text("80×1MB 突发延迟抖动与供电稳定性")
                            .font(.caption.weight(.semibold))
                            .foregroundColor(FGTheme.textSecondary)
                        Spacer()
                        StatusPill(
                            text: "卡顿 \(result.stutterCount) 次 · P99 \(String(format: "%.1fms", result.burstLatencyP99Ms))",
                            color: result.stutterCount >= 2 ? FGTheme.crimson : FGTheme.writeEmerald
                        )
                    }
                    BurstJitterChartView(samples: result.burstSamples)
                    HStack {
                        Text(String(format: "平均延迟 %.2f ms", result.burstLatencyAvgMs))
                        Spacer()
                        Text(String(format: "速度抖动 CV %.1f%%", result.jitterCVPercent))
                    }
                    .font(.caption2.monospacedDigit())
                    .foregroundColor(FGTheme.textMuted)
                }
                .fgCard()
            }

            // Filesystem & ProRes
            VStack(alignment: .leading, spacing: 8) {
                Text("文件系统审计与外录检查")
                    .font(.caption.weight(.semibold))
                    .foregroundColor(FGTheme.textSecondary)
                ForEach(result.fileSystemAudit, id: \.self) { line in
                    HStack(alignment: .top, spacing: 6) {
                        Image(systemName: "checkmark.shield")
                            .font(.caption)
                            .foregroundColor(FGTheme.readCyan)
                        Text(line)
                            .font(.caption)
                            .foregroundColor(FGTheme.textPrimary)
                    }
                }
                Divider().background(FGTheme.border)
                Text(result.proResReadiness.bottleneckNote)
                    .font(.caption)
                    .foregroundColor(result.proResReadiness.supports4K60 ? FGTheme.writeEmerald : FGTheme.amber)
            }
            .fgCard()

            // Recommendations
            VStack(alignment: .leading, spacing: 6) {
                Text("诊断与优化建议")
                    .font(.caption.weight(.semibold))
                    .foregroundColor(FGTheme.writeEmerald)
                ForEach(result.recommendations, id: \.self) { rec in
                    Text("• \(rec)")
                        .font(.caption)
                        .foregroundColor(FGTheme.textPrimary)
                }
            }
            .fgCard()
        }
    }
}
