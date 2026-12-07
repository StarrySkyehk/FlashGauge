import SwiftUI

struct NANDAwarenessSection: View {
    @EnvironmentObject private var appState: AppState
    let onExport: (HistoryRecord) -> Void

    private var targetId: String {
        appState.storageManager.selectedTargetID
    }

    private var activeStressRecord: HistoryRecord? {
        if let latest = appState.latestStressRecord, latest.targetId == targetId {
            return latest
        }
        return appState.historyStore.records.first(where: {
            if $0.targetId == targetId, case .stress = $0.payload { return true }
            return false
        })
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            if appState.activeTask == .stress, let prog = appState.stressProgress {
                VStack(alignment: .leading, spacing: 10) {
                    StatusPill(text: "正在采集颗粒特征曲线...", color: FGTheme.amber)
                    Text(String(format: "已写入 %.2f / %.1f GB · 当前速度 %@", prog.writtenGB, prog.targetGB, FGFormat.mbps(prog.instantMBps)))
                        .font(.caption.monospacedDigit())
                    ProgressView(value: min(1.0, prog.writtenGB / max(prog.targetGB, 0.1)))
                        .tint(FGTheme.amber)
                }
                .fgCard(elevated: true)
            } else {
                Button {
                    appState.startStressTest(overrideTargetGB: 10.0)
                } label: {
                    HStack {
                        Image(systemName: "cpu.fill")
                        Text(appState.isBusy ? "其他任务进行中..." : "一键启动 10GB 颗粒意识深度探测")
                            .font(.headline)
                    }
                    .foregroundColor(FGTheme.canvas)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 14)
                    .background(appState.isBusy ? FGTheme.textMuted : FGTheme.violet)
                    .cornerRadius(14)
                }
                .disabled(appState.isBusy)
            }

            if let record = activeStressRecord, case let .stress(stressRes) = record.payload {
                nandReportBody(record: record, report: stressRes.nandReport, slc: stressRes.slcAnalysis)
            } else {
                VStack(alignment: .leading, spacing: 8) {
                    Label("尚未对当前卷进行颗粒探测", systemImage: "memorychip")
                        .font(.subheadline.weight(.semibold))
                        .foregroundColor(FGTheme.violet)
                    Text("颗粒意识报告会结合“缓外直写绝对速率”、“SLC 跌落幅度”、“二段折叠效应”与“随机 4K 响应”，综合推断当前卷更接近 TLC 还是 QLC 颗粒，并给出寿命余量与 ProRes 录制适配建议。")
                        .font(.caption)
                        .foregroundColor(FGTheme.textSecondary)
                        .lineSpacing(4)
                }
                .fgCard()
            }
        }
    }

    private func nandReportBody(record: HistoryRecord, report: NANDInferenceReport, slc: SLCCacheAnalysis) -> some View {
        let tint = FGTheme.nandColor(report.inferredType)
        return VStack(alignment: .leading, spacing: 12) {
            HStack {
                VStack(alignment: .leading, spacing: 4) {
                    Text("颗粒推断结论")
                        .font(.caption)
                        .foregroundColor(FGTheme.textSecondary)
                    Text(report.inferredType.displayName)
                        .font(.title3.bold())
                        .foregroundColor(tint)
                }
                Spacer()
                VStack(alignment: .trailing, spacing: 4) {
                    StatusPill(text: "置信度 \(report.confidencePercent)%", color: tint)
                    Button {
                        onExport(record)
                    } label: {
                        Label("分享报告", systemImage: "square.and.arrow.up")
                            .font(.caption2.weight(.semibold))
                            .foregroundColor(FGTheme.readCyan)
                    }
                }
            }
            .fgCard(elevated: true, border: tint.opacity(0.45))

            // ProRes Compatibility Badges
            VStack(alignment: .leading, spacing: 8) {
                Text("Apple ProRes 视频直录兼容性 (基于缓外真实直写)")
                    .font(.caption.weight(.semibold))
                    .foregroundColor(FGTheme.textSecondary)

                HStack(spacing: 8) {
                    proResBadge(label: "4K 30fps", ok: report.proResReadiness.supports4K30)
                    proResBadge(label: "4K 60fps", ok: report.proResReadiness.supports4K60)
                    proResBadge(label: "4K 120fps", ok: report.proResReadiness.supports4K120)
                }

                Text(report.proResReadiness.bottleneckNote)
                    .font(.caption)
                    .foregroundColor(FGTheme.textPrimary)
            }
            .fgCard()

            // Evidence Breakdown
            VStack(alignment: .leading, spacing: 10) {
                Text("多维工程证据链")
                    .font(.caption.weight(.semibold))
                    .foregroundColor(FGTheme.textSecondary)

                ForEach(report.evidence) { factor in
                    VStack(alignment: .leading, spacing: 4) {
                        HStack {
                            Text(factor.title)
                                .font(.caption.weight(.semibold))
                                .foregroundColor(FGTheme.textPrimary)
                            Spacer()
                            StatusPill(text: factor.weightLabel, color: FGTheme.readCyan)
                        }
                        Text(factor.measuredValue)
                            .font(.subheadline.bold().monospacedDigit())
                            .foregroundColor(FGTheme.writeEmerald)
                        Text(factor.interpretation)
                            .font(.caption2)
                            .foregroundColor(FGTheme.textSecondary)
                    }
                    .padding(10)
                    .background(FGTheme.cardElevated)
                    .cornerRadius(10)
                }
            }
            .fgCard()

            // Lifespan & Free Space Advice
            VStack(alignment: .leading, spacing: 6) {
                HStack {
                    Label("健康与可用空间建议", systemImage: "heart.text.square.fill")
                        .font(.caption.weight(.semibold))
                        .foregroundColor(FGTheme.writeEmerald)
                    Spacer()
                    StatusPill(text: "建议预留 ≥ \(report.recommendedFreeSpacePercent)% 空间", color: FGTheme.writeEmerald)
                }
                Text(report.lifespanAdvice)
                    .font(.caption)
                    .foregroundColor(FGTheme.textPrimary)
                if !slc.exhaustionDetected {
                    Text("提示：本次连续写入未耗尽缓存，若需更高置信度可在“持续写入”页增大至 20–50 GB。")
                        .font(.caption2)
                        .foregroundColor(FGTheme.amber)
                }
            }
            .fgCard()

            Text(report.disclaimer)
                .font(.caption2)
                .foregroundColor(FGTheme.textMuted)
                .padding(.horizontal, 4)
        }
    }

    private func proResBadge(label: String, ok: Bool) -> some View {
        HStack(spacing: 4) {
            Image(systemName: ok ? "checkmark.circle.fill" : "xmark.circle.fill")
            Text(label)
        }
        .font(.caption.weight(.semibold))
        .foregroundColor(ok ? FGTheme.writeEmerald : FGTheme.crimson)
        .frame(maxWidth: .infinity)
        .padding(.vertical, 8)
        .background((ok ? FGTheme.writeEmerald : FGTheme.crimson).opacity(0.12))
        .cornerRadius(10)
    }
}
