import SwiftUI

struct ScenarioSuiteView: View {
    @EnvironmentObject private var appState: AppState
    @State private var exportRecord: HistoryRecord?

    private var isRunning: Bool { appState.activeTask == .scenarios }

    private var latestResult: ScenarioSuiteResult? {
        if let rec = appState.latestScenarioRecord, case let .scenarios(res) = rec.payload {
            return res
        }
        return nil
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

                        if isRunning, let prog = appState.scenarioProgress {
                            liveScenarioHUD(prog)
                        } else {
                            Button {
                                appState.startScenarios()
                            } label: {
                                HStack(spacing: 10) {
                                    Image(systemName: "play.circle.fill")
                                        .font(.title3)
                                    Text(appState.isBusy ? "其他任务进行中..." : "一键运行全部 5 项真实场景测试")
                                        .font(.headline)
                                }
                                .foregroundColor(FGTheme.canvas)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 14)
                                .background(
                                    LinearGradient(
                                        colors: appState.isBusy ? [FGTheme.textMuted, FGTheme.textMuted] : [FGTheme.readCyan, FGTheme.violet],
                                        startPoint: .leading,
                                        endPoint: .trailing
                                    )
                                )
                                .cornerRadius(14)
                            }
                            .disabled(appState.isBusy)
                        }

                        if let suite = latestResult, let rec = appState.latestScenarioRecord {
                            overallSummaryBanner(suite: suite, record: rec)
                        }

                        ForEach(ScenarioKind.allCases) { kind in
                            scenarioCard(
                                kind: kind,
                                item: latestResult?.items.first(where: { $0.kind == kind })
                            )
                        }
                    }
                    .padding()
                }
            }
            .navigationTitle("真实场景模拟测试集")
            .navigationBarTitleDisplayMode(.inline)
            .sheet(item: $exportRecord) { rec in
                ExportReportSheet(record: rec)
            }
        }
    }

    private func liveScenarioHUD(_ prog: ScenarioProgress) -> some View {
        VStack(spacing: 10) {
            HStack {
                StatusPill(text: prog.statusMessage, color: FGTheme.readCyan)
                Spacer()
                Text("\(prog.completedCount) / \(prog.totalCount)")
                    .font(.caption.bold().monospacedDigit())
                    .foregroundColor(FGTheme.writeEmerald)
            }
            ProgressView(value: Double(prog.completedCount), total: Double(max(prog.totalCount, 1)))
                .tint(FGTheme.readCyan)
            Button(role: .destructive) {
                appState.cancelActiveTask()
            } label: {
                Text("中止测试集")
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

    private func overallSummaryBanner(suite: ScenarioSuiteResult, record: HistoryRecord) -> some View {
        HStack(spacing: 14) {
            VStack(alignment: .leading, spacing: 4) {
                Text("真实体验综合评分")
                    .font(.caption)
                    .foregroundColor(FGTheme.textSecondary)
                HStack(alignment: .firstTextBaseline, spacing: 4) {
                    Text("\(suite.overallScore)")
                        .font(.system(size: 34, weight: .bold, design: .rounded).monospacedDigit())
                        .foregroundColor(suite.overallScore >= 75 ? FGTheme.writeEmerald : FGTheme.amber)
                    Text("/ 100")
                        .font(.caption)
                        .foregroundColor(FGTheme.textSecondary)
                }
                Text(suite.overallVerdict)
                    .font(.caption)
                    .foregroundColor(FGTheme.textPrimary)
            }
            Spacer()
            Button {
                exportRecord = record
            } label: {
                Image(systemName: "square.and.arrow.up")
                    .font(.subheadline.weight(.semibold))
                    .foregroundColor(FGTheme.canvas)
                    .padding(10)
                    .background(FGTheme.readCyan)
                    .clipShape(Circle())
            }
        }
        .fgCard(elevated: true, border: FGTheme.readCyan.opacity(0.4))
    }

    private func scenarioCard(kind: ScenarioKind, item: ScenarioItemResult?) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 10) {
                Image(systemName: kind.systemImage)
                    .font(.title3)
                    .foregroundColor(FGTheme.readCyan)
                    .frame(width: 36, height: 36)
                    .background(FGTheme.readCyan.opacity(0.14))
                    .cornerRadius(10)

                VStack(alignment: .leading, spacing: 2) {
                    Text(kind.title)
                        .font(.subheadline.weight(.semibold))
                        .foregroundColor(FGTheme.textPrimary)
                    Text(kind.subtitle)
                        .font(.caption2)
                        .foregroundColor(FGTheme.textSecondary)
                }
                Spacer()

                if let item {
                    StatusPill(
                        text: "\(item.score)分 · \(item.passed ? "达标" : "受限")",
                        color: item.passed ? FGTheme.writeEmerald : FGTheme.amber
                    )
                } else {
                    Button {
                        appState.startScenarios(kinds: [kind])
                    } label: {
                        Text("单测")
                            .font(.caption.weight(.semibold))
                            .foregroundColor(FGTheme.readCyan)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 5)
                            .background(FGTheme.readCyan.opacity(0.14))
                            .cornerRadius(8)
                    }
                    .disabled(appState.isBusy)
                }
            }

            if let item {
                Divider().background(FGTheme.border)
                HStack {
                    Text(item.primaryMetricLabel)
                        .font(.caption)
                        .foregroundColor(FGTheme.textSecondary)
                    Spacer()
                    Text(item.primaryMetricValue)
                        .font(.headline.bold().monospacedDigit())
                        .foregroundColor(item.passed ? FGTheme.writeEmerald : FGTheme.amber)
                }
                ForEach(item.secondaryDetails, id: \.self) { detail in
                    Text("• \(detail)")
                        .font(.caption2.monospacedDigit())
                        .foregroundColor(FGTheme.textSecondary)
                }
                HStack {
                    Text(item.verdict)
                        .font(.caption)
                        .foregroundColor(FGTheme.textPrimary)
                    Spacer()
                    Button {
                        appState.startScenarios(kinds: [kind])
                    } label: {
                        Text("重测")
                            .font(.caption2.weight(.semibold))
                            .foregroundColor(FGTheme.readCyan)
                    }
                    .disabled(appState.isBusy)
                }
            }
        }
        .fgCard()
    }
}
