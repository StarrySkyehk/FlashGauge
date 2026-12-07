import Charts
import SwiftUI

enum TrendChartMode: String, CaseIterable, Identifiable {
    case overTime = "时间趋势"
    case vsOccupancy = "占用率关联"

    var id: String { rawValue }
}

struct HistoryAndProfilesView: View {
    @EnvironmentObject private var appState: AppState
    @State private var selectedDriveID: String?
    @State private var trendMode: TrendChartMode = .overTime
    @State private var showCompareSheet = false
    @State private var showClearConfirm = false

    private var filteredRecords: [HistoryRecord] {
        if let id = selectedDriveID {
            return appState.historyStore.records.filter { $0.targetId == id }
        }
        return appState.historyStore.records
    }

    var body: some View {
        NavigationStack {
            ZStack {
                FGTheme.canvas.ignoresSafeArea()
                ScrollView {
                    VStack(alignment: .leading, spacing: 14) {
                        deviceHeaderCard

                        if !appState.historyStore.driveProfiles.isEmpty {
                            profilesCarousel
                            trendSection
                            referenceComparisonCard
                        }

                        historyListSection
                    }
                    .padding()
                }
            }
            .navigationTitle("设备档案与历史追踪")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .navigationBarTrailing) {
                    HStack(spacing: 12) {
                        Button {
                            showCompareSheet = true
                        } label: {
                            Image(systemName: "arrow.left.arrow.right")
                        }
                        .disabled(appState.historyStore.records.count < 2)

                        Menu {
                            Button(role: .destructive) {
                                showClearConfirm = true
                            } label: {
                                Label("清空全部历史档案", systemImage: "trash")
                            }
                        } label: {
                            Image(systemName: "ellipsis.circle")
                        }
                        .disabled(appState.historyStore.records.isEmpty)
                    }
                }
            }
            .sheet(isPresented: $showCompareSheet) {
                CompareRecordsView(records: appState.historyStore.records)
            }
            .confirmationDialog("确认清空历史档案？", isPresented: $showClearConfirm, titleVisibility: .visible) {
                Button("清空全部记录", role: .destructive) {
                    appState.historyStore.clearAll()
                    selectedDriveID = nil
                }
                Button("取消", role: .cancel) {}
            }
        }
    }

    private var deviceHeaderCard: some View {
        let internalMeta = appState.storageManager.targets.first?.metadata
        let thermal = BenchmarkEngine.currentThermalLevel()
        return VStack(alignment: .leading, spacing: 8) {
            HStack {
                Label(DeviceInfoService.friendlyDeviceName(), systemImage: "iphone.gen3")
                    .font(.headline)
                    .foregroundColor(FGTheme.textPrimary)
                Spacer()
                StatusPill(text: "热状态 L\(thermal)", color: FGTheme.thermalColor(thermal))
            }
            Text("主机 USB 能力：\(DeviceInfoService.hostUSBPortSpec().displayName)")
                .font(.caption)
                .foregroundColor(FGTheme.readCyan)
            if let internalMeta {
                Text("机身内置容量：已用 \(FGFormat.bytes(internalMeta.usedBytes)) / 总 \(FGFormat.bytes(internalMeta.totalBytes)) (\(String(format: "%.1f%%", internalMeta.occupancyPercent)))")
                    .font(.caption2.monospacedDigit())
                    .foregroundColor(FGTheme.textSecondary)
            }
        }
        .fgCard(elevated: true)
    }

    private var profilesCarousel: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text("存储设备档案 (\(appState.historyStore.driveProfiles.count))")
                    .font(.subheadline.weight(.semibold))
                Spacer()
                if selectedDriveID != nil {
                    Button("显示全部") {
                        selectedDriveID = nil
                    }
                    .font(.caption)
                    .foregroundColor(FGTheme.readCyan)
                }
            }

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 10) {
                    ForEach(appState.historyStore.driveProfiles) { profile in
                        let selected = selectedDriveID == profile.id
                        Button {
                            selectedDriveID = selected ? nil : profile.id
                        } label: {
                            VStack(alignment: .leading, spacing: 6) {
                                HStack {
                                    Image(systemName: profile.isExternal ? "externaldrive.fill" : "internaldrive.fill")
                                        .foregroundColor(profile.isExternal ? FGTheme.writeEmerald : FGTheme.readCyan)
                                    Text(profile.displayName)
                                        .font(.caption.bold())
                                        .foregroundColor(FGTheme.textPrimary)
                                        .lineLimit(1)
                                }
                                HStack(spacing: 6) {
                                    StatusPill(text: profile.fileSystemType, color: FGTheme.readCyan)
                                    if let nand = profile.latestNANDType {
                                        StatusPill(text: nand.shortBadge, color: FGTheme.nandColor(nand))
                                    }
                                }
                                Text(profileSummaryLine(profile))
                                    .font(.caption2.monospacedDigit())
                                    .foregroundColor(FGTheme.textSecondary)
                                Text("共 \(profile.runCount) 次记录")
                                    .font(.caption2)
                                    .foregroundColor(FGTheme.textMuted)
                            }
                            .padding(12)
                            .frame(width: 210, alignment: .leading)
                            .background(selected ? FGTheme.cardElevated : FGTheme.card)
                            .cornerRadius(14)
                            .overlay(
                                RoundedRectangle(cornerRadius: 14, style: .continuous)
                                    .stroke(selected ? FGTheme.readCyan : FGTheme.border, lineWidth: selected ? 1.5 : 1)
                            )
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
        }
    }

    private func profileSummaryLine(_ profile: DriveProfile) -> String {
        let r = profile.bestSeqReadMBps.map { String(format: "读%.0f", $0) } ?? "读--"
        let w = profile.bestSeqWriteMBps.map { String(format: "写%.0f", $0) } ?? "写--"
        return "\(r) / \(w) MB/s"
    }

    private struct TrendPoint: Identifiable {
        let id: UUID
        let date: Date
        let occupancy: Double
        let speedMBps: Double
        let series: String
    }

    private var trendPoints: [TrendPoint] {
        var pts: [TrendPoint] = []
        let chronological = filteredRecords.sorted(by: { $0.timestamp < $1.timestamp })
        for rec in chronological {
            switch rec.payload {
            case let .benchmark(b):
                if let sr = b.seqRead?.median {
                    pts.append(TrendPoint(id: UUID(), date: rec.timestamp, occupancy: rec.deviceSnapshot.occupancyPercent, speedMBps: sr, series: "顺序读"))
                }
                if let sw = b.seqWrite?.median {
                    pts.append(TrendPoint(id: UUID(), date: rec.timestamp, occupancy: rec.deviceSnapshot.occupancyPercent, speedMBps: sw, series: "顺序写"))
                }
            case let .stress(s):
                pts.append(TrendPoint(id: UUID(), date: rec.timestamp, occupancy: rec.deviceSnapshot.occupancyPercent, speedMBps: s.slcAnalysis.postCacheSpeedMBps, series: "缓外直写"))
            default:
                break
            }
        }
        return pts
    }

    private var trendSection: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text("历史性能演化曲线")
                    .font(.subheadline.weight(.semibold))
                Spacer()
                Picker("模式", selection: $trendMode) {
                    ForEach(TrendChartMode.allCases) { m in
                        Text(m.rawValue).tag(m)
                    }
                }
                .pickerStyle(.segmented)
                .frame(width: 170)
            }

            if trendPoints.isEmpty {
                Text("当前筛选尚无足够的基准或压力测试数据用于绘制曲线。")
                    .font(.caption)
                    .foregroundColor(FGTheme.textMuted)
                    .padding(.vertical, 20)
            } else if trendMode == .overTime {
                Chart(trendPoints) { pt in
                    LineMark(
                        x: .value("时间", pt.date),
                        y: .value("速度 (MB/s)", pt.speedMBps)
                    )
                    .foregroundStyle(by: .value("指标", pt.series))

                    PointMark(
                        x: .value("时间", pt.date),
                        y: .value("速度 (MB/s)", pt.speedMBps)
                    )
                    .foregroundStyle(by: .value("指标", pt.series))
                }
                .chartForegroundStyleScale([
                    "顺序读": FGTheme.readCyan,
                    "顺序写": FGTheme.writeEmerald,
                    "缓外直写": FGTheme.amber
                ])
                .frame(height: 180)
            } else {
                Chart(trendPoints) { pt in
                    PointMark(
                        x: .value("占用率 (%)", pt.occupancy),
                        y: .value("速度 (MB/s)", pt.speedMBps)
                    )
                    .foregroundStyle(by: .value("指标", pt.series))
                }
                .chartXScale(domain: 0...100)
                .chartForegroundStyleScale([
                    "顺序读": FGTheme.readCyan,
                    "顺序写": FGTheme.writeEmerald,
                    "缓外直写": FGTheme.amber
                ])
                .frame(height: 180)
            }
        }
        .fgCard()
    }

    private var referenceComparisonCard: some View {
        let activeProfile = appState.historyStore.driveProfiles.first(where: { $0.id == selectedDriveID })
            ?? appState.historyStore.driveProfiles.first

        return VStack(alignment: .leading, spacing: 8) {
            Text("参考硬件梯队对照")
                .font(.caption.weight(.semibold))
                .foregroundColor(FGTheme.textSecondary)

            if let prof = activeProfile, let bestR = prof.bestSeqReadMBps {
                Text("\(prof.displayName) 最佳顺序读 \(Int(bestR)) MB/s")
                    .font(.caption.bold())
                    .foregroundColor(FGTheme.readCyan)
            }

            ForEach(ReferenceBaseline.builtInTiers) { tier in
                HStack {
                    VStack(alignment: .leading, spacing: 1) {
                        Text(tier.name)
                            .font(.caption2.weight(.semibold))
                            .foregroundColor(FGTheme.textPrimary)
                        Text(tier.notes)
                            .font(.caption2)
                            .foregroundColor(FGTheme.textMuted)
                    }
                    Spacer()
                    Text("\(Int(tier.seqReadMBps)) / \(Int(tier.seqWriteMBps)) MB/s")
                        .font(.caption2.monospacedDigit())
                        .foregroundColor(FGTheme.textSecondary)
                }
                .padding(.vertical, 2)
            }
        }
        .fgCard()
    }

    private var historyListSection: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text("历史测试记录 (\(filteredRecords.count))")
                    .font(.subheadline.weight(.semibold))
                Spacer()
                if appState.historyStore.records.count >= 2 {
                    Button("对比两条记录") {
                        showCompareSheet = true
                    }
                    .font(.caption.weight(.semibold))
                    .foregroundColor(FGTheme.readCyan)
                }
            }

            if filteredRecords.isEmpty {
                VStack(spacing: 8) {
                    Image(systemName: "clock.arrow.circlepath")
                        .font(.title2)
                        .foregroundColor(FGTheme.textMuted)
                    Text("尚无测试记录，完成任意测试后将自动建立设备档案。")
                        .font(.caption)
                        .foregroundColor(FGTheme.textMuted)
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 24)
                .fgCard()
            } else {
                ForEach(filteredRecords) { rec in
                    NavigationLink {
                        RecordDetailView(record: rec)
                    } label: {
                        historyRow(rec)
                    }
                    .buttonStyle(.plain)
                    .contextMenu {
                        Button(role: .destructive) {
                            appState.historyStore.deleteRecord(id: rec.id)
                        } label: {
                            Label("删除记录", systemImage: "trash")
                        }
                    }
                }
            }
        }
    }

    private func historyRow(_ rec: HistoryRecord) -> some View {
        HStack(spacing: 12) {
            Image(systemName: rec.payload.systemImage)
                .font(.title3)
                .foregroundColor(FGTheme.readCyan)
                .frame(width: 34, height: 34)
                .background(FGTheme.readCyan.opacity(0.14))
                .cornerRadius(9)

            VStack(alignment: .leading, spacing: 3) {
                HStack {
                    Text(rec.payload.categoryTitle)
                        .font(.subheadline.weight(.semibold))
                        .foregroundColor(FGTheme.textPrimary)
                    StatusPill(text: rec.targetName, color: rec.isExternal ? FGTheme.writeEmerald : FGTheme.readCyan)
                }
                Text(headlineMetric(for: rec))
                    .font(.caption.monospacedDigit())
                    .foregroundColor(FGTheme.textSecondary)
                Text("\(FGFormat.dateFull(rec.timestamp)) · 占用 \(String(format: "%.0f%%", rec.deviceSnapshot.occupancyPercent))")
                    .font(.caption2.monospacedDigit())
                    .foregroundColor(FGTheme.textMuted)
            }
            Spacer()
            Image(systemName: "chevron.right")
                .font(.caption)
                .foregroundColor(FGTheme.textMuted)
        }
        .fgCard()
    }

    private func headlineMetric(for rec: HistoryRecord) -> String {
        switch rec.payload {
        case let .benchmark(b):
            let sr = b.seqRead.map { String(format: "读 %.0f", $0.median) } ?? ""
            let sw = b.seqWrite.map { String(format: "写 %.0f", $0.median) } ?? ""
            let r4k = (b.random4KReadHighQD ?? b.random4KReadQ1).map { String(format: "4K读 %.0f IOPS", $0.iops.median) } ?? ""
            return [sr, sw, r4k].filter { !$0.isEmpty }.joined(separator: " · ")
        case let .stress(s):
            return String(format: "写 %.1fGB · 缓内 %.0f → 缓外 %.0f MB/s", s.totalWrittenGB, s.slcAnalysis.slcSpeedMBps, s.slcAnalysis.postCacheSpeedMBps)
        case let .occupancy(o):
            return o.degradationKneePercent.map { String(format: "%.0f%% 占用处现拐点 · 写降 %.1f%%", $0, o.seqWriteDropPercent) } ?? "全段占用模拟完成"
        case let .diagnostics(d):
            return "\(d.estimatedTier.shortName) · 健康分 \(d.healthScore)/100"
        case let .scenarios(sc):
            return "综合评分 \(sc.overallScore)/100 · \(sc.items.count) 项场景"
        }
    }
}
