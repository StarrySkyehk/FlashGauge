import SwiftUI

struct BenchmarkView: View {
    @EnvironmentObject private var appState: AppState
    @State private var showConfigSheet = false
    @State private var exportRecord: HistoryRecord?

    private var isRunningThis: Bool {
        appState.activeTask == .benchmark
    }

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

                        if let alert = appState.historyStore.degradationAlert(for: appState.storageManager.selectedTargetID) {
                            HStack(spacing: 8) {
                                Image(systemName: "exclamationmark.triangle.fill")
                                    .foregroundColor(FGTheme.amber)
                                Text(alert)
                                    .font(.caption)
                                    .foregroundColor(FGTheme.amber)
                            }
                            .fgCard(border: FGTheme.amber.opacity(0.45))
                        }

                        quickConfigSection

                        if isRunningThis, let prog = appState.benchmarkProgress {
                            liveProgressHUD(prog)
                        } else {
                            actionControlBar
                        }

                        if let record = appState.latestBenchmarkRecord,
                           case let .benchmark(result) = record.payload {
                            BenchmarkResultSection(record: record, result: result) {
                                exportRecord = record
                            }
                        } else if !isRunningThis {
                            emptyGuideCard
                        }
                    }
                    .padding()
                }
            }
            .navigationTitle("FlashGauge 基准测速")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .navigationBarTrailing) {
                    Button {
                        showConfigSheet = true
                    } label: {
                        Label("配置", systemImage: "slider.horizontal.3")
                    }
                    .disabled(appState.isBusy)
                }
            }
            .sheet(isPresented: $showConfigSheet) {
                BenchmarkConfigSheet(config: $appState.benchmarkConfig)
            }
            .sheet(item: $exportRecord) { rec in
                ExportReportSheet(record: rec)
            }
        }
    }

    private var quickConfigSection: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text("测试模式")
                    .font(.caption.weight(.semibold))
                    .foregroundColor(FGTheme.textSecondary)
                Spacer()
                Button {
                    showConfigSheet = true
                } label: {
                    HStack(spacing: 4) {
                        Image(systemName: "gearshape.fill")
                        Text("高级参数")
                    }
                    .font(.caption.weight(.medium))
                    .foregroundColor(FGTheme.readCyan)
                }
                .disabled(appState.isBusy)
            }

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(BenchmarkWorkload.allCases) { mode in
                        let selected = appState.benchmarkConfig.workload == mode
                        Button {
                            appState.benchmarkConfig.workload = mode
                        } label: {
                            Text(mode.displayName)
                                .font(.caption.weight(.semibold))
                                .foregroundColor(selected ? FGTheme.canvas : FGTheme.textPrimary)
                                .padding(.horizontal, 12)
                                .padding(.vertical, 7)
                                .background(selected ? FGTheme.readCyan : FGTheme.cardElevated)
                                .cornerRadius(10)
                        }
                        .disabled(appState.isBusy)
                    }
                }
            }

            HStack(spacing: 8) {
                Text("重复统计:")
                    .font(.caption)
                    .foregroundColor(FGTheme.textSecondary)
                ForEach([3, 6], id: \.self) { count in
                    let active = appState.benchmarkConfig.repeatCount == count
                    Button {
                        appState.benchmarkConfig.repeatCount = count
                    } label: {
                        Text("\(count) 次\(count == 3 ? " (标准)" : " (高稳)")")
                            .font(.caption2.weight(.semibold))
                            .foregroundColor(active ? FGTheme.canvas : FGTheme.textPrimary)
                            .padding(.horizontal, 9)
                            .padding(.vertical, 5)
                            .background(active ? FGTheme.writeEmerald : FGTheme.cardElevated)
                            .cornerRadius(8)
                    }
                    .disabled(appState.isBusy)
                }
                Spacer()
                Button {
                    showConfigSheet = true
                } label: {
                    Text(summaryChipText)
                        .font(.caption2.monospacedDigit())
                        .foregroundColor(FGTheme.textSecondary)
                        .lineLimit(1)
                }
                .disabled(appState.isBusy)
            }
        }
        .fgCard()
    }

    private var summaryChipText: String {
        let c = appState.benchmarkConfig
        let sizeStr = c.sequentialFileSizeMB >= 1024 ? "\(c.sequentialFileSizeMB / 1024)G" : "\(c.sequentialFileSizeMB)M"
        let blkStr = c.sequentialBlockSizeKB >= 1024 ? "\(c.sequentialBlockSizeKB / 1024)M" : "\(c.sequentialBlockSizeKB)K"
        return "\(sizeStr) · \(blkStr)块 · \(c.repeatCount)轮"
    }

    private var actionControlBar: some View {
        Button {
            appState.startBenchmark()
        } label: {
            HStack(spacing: 10) {
                Image(systemName: "play.fill")
                Text(appState.isBusy ? "其他任务进行中..." : "开始 \(appState.benchmarkConfig.repeatCount) 轮精准测速")
                    .font(.headline)
            }
            .foregroundColor(FGTheme.canvas)
            .frame(maxWidth: .infinity)
            .padding(.vertical, 14)
            .background(
                LinearGradient(
                    colors: appState.isBusy ? [FGTheme.textMuted, FGTheme.textMuted] : [FGTheme.readCyan, FGTheme.writeEmerald],
                    startPoint: .leading,
                    endPoint: .trailing
                )
            )
            .cornerRadius(14)
        }
        .disabled(appState.isBusy)
    }

    private func liveProgressHUD(_ prog: BenchmarkProgress) -> some View {
        VStack(spacing: 12) {
            HStack {
                StatusPill(text: prog.phaseName, color: FGTheme.readCyan)
                Spacer()
                StatusPill(
                    text: "热状态 L\(prog.thermalLevel)",
                    color: FGTheme.thermalColor(prog.thermalLevel)
                )
            }

            if prog.liveIOPS > 0 {
                MetricGaugeView(
                    value: prog.liveIOPS,
                    maxReference: 60000,
                    unit: "IOPS",
                    label: String(format: "%.1f MB/s", prog.liveMBps),
                    tint: FGTheme.writeEmerald
                )
            } else {
                MetricGaugeView(
                    value: prog.liveMBps,
                    maxReference: appState.storageManager.selectedTarget.isExternal ? 1200 : 3000,
                    unit: "MB/s",
                    label: "第 \(prog.currentRound)/\(prog.totalRounds) 轮",
                    tint: FGTheme.readCyan
                )
            }

            ProgressView(value: prog.fractionCompleted)
                .tint(FGTheme.readCyan)

            LiveSpeedChartView(samples: prog.recentSamples, tint: FGTheme.readCyan, height: 130)

            Button(role: .destructive) {
                appState.cancelActiveTask()
            } label: {
                Label("停止测速并清理临时文件", systemImage: "stop.fill")
                    .font(.subheadline.weight(.semibold))
                    .foregroundColor(.white)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 11)
                    .background(FGTheme.crimson)
                    .cornerRadius(12)
            }
        }
        .fgCard(elevated: true, border: FGTheme.readCyan.opacity(0.4))
    }

    private var emptyGuideCard: some View {
        VStack(alignment: .leading, spacing: 8) {
            Label("抗波动精准测速引擎", systemImage: "checkmark.seal.fill")
                .font(.subheadline.weight(.semibold))
                .foregroundColor(FGTheme.readCyan)
            Text("• 每次 I/O 启用 F_NOCACHE 与 F_RDAHEAD=0 绕过系统内存缓存，并采用高熵不可压缩随机页盐。\n• 默认至少 3 次或 6 次重复测试，计算中位数、极差与变异系数 (CV%)，彻底告别单次跑分虚高或波动。\n• 点击右上角或顶部栏可挂载外接 USB-C / Lightning U盘、SD 卡或固态硬盘。")
                .font(.caption)
                .foregroundColor(FGTheme.textSecondary)
                .lineSpacing(4)
        }
        .fgCard()
    }
}

struct BenchmarkResultSection: View {
    let record: HistoryRecord
    let result: BenchmarkRunResult
    let onExport: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text("最近测速结果")
                        .font(.headline)
                        .foregroundColor(FGTheme.textPrimary)
                    Text("用时 \(FGFormat.duration(result.totalDurationSeconds)) · 热状态 \(result.initialThermalLevel)→\(result.peakThermalLevel)")
                        .font(.caption2.monospacedDigit())
                        .foregroundColor(FGTheme.textSecondary)
                }
                Spacer()
                Button(action: onExport) {
                    Label("分享报告", systemImage: "square.and.arrow.up")
                        .font(.caption.weight(.semibold))
                        .foregroundColor(FGTheme.canvas)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 7)
                        .background(FGTheme.readCyan)
                        .cornerRadius(10)
                }
            }

            if let sr = result.seqRead {
                StatSummaryTile(title: "顺序读取 (Sequential Read)", summary: sr, tint: FGTheme.readCyan)
            }
            if let sw = result.seqWrite {
                StatSummaryTile(title: "顺序写入 (Sequential Write)", summary: sw, tint: FGTheme.writeEmerald)
            }
            if let mx = result.mixed {
                StatSummaryTile(title: "混合读写 70/30", summary: mx, tint: FGTheme.violet)
            }

            if let r1 = result.random4KReadQ1 {
                Random4KTile(title: "随机 4K 读取 · 单队列 Q1", metric: r1, tint: FGTheme.readCyan)
            }
            if let w1 = result.random4KWriteQ1 {
                Random4KTile(title: "随机 4K 写入 · 单队列 Q1", metric: w1, tint: FGTheme.writeEmerald)
            }
            if let rh = result.random4KReadHighQD {
                Random4KTile(title: "随机 4K 读取 · 高并发 Q\(rh.queueDepth)", metric: rh, tint: FGTheme.readCyan)
            }
            if let wh = result.random4KWriteHighQD {
                Random4KTile(title: "随机 4K 写入 · 高并发 Q\(wh.queueDepth)", metric: wh, tint: FGTheme.writeEmerald)
            }

            if let sr = result.seqRead, sr.samples.count >= 2 {
                RoundComparisonChartView(label: "顺序读取", summary: sr, tint: FGTheme.readCyan)
            }
            if let sw = result.seqWrite, sw.samples.count >= 2 {
                RoundComparisonChartView(label: "顺序写入", summary: sw, tint: FGTheme.writeEmerald)
            }

            VStack(alignment: .leading, spacing: 6) {
                Label("稳定性诊断与波动归因", systemImage: "waveform.badge.magnifyingglass")
                    .font(.caption.weight(.semibold))
                    .foregroundColor(FGTheme.amber)
                Text(result.stabilityDiagnosis)
                    .font(.caption)
                    .foregroundColor(FGTheme.textSecondary)
            }
            .fgCard()
        }
    }
}
