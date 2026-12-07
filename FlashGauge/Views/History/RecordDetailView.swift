import SwiftUI

struct RecordDetailView: View {
    let record: HistoryRecord
    @EnvironmentObject private var appState: AppState
    @Environment(\.dismiss) private var dismiss
    @State private var showExportSheet = false

    var body: some View {
        ZStack {
            FGTheme.canvas.ignoresSafeArea()
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    metadataHeader

                    switch record.payload {
                    case let .benchmark(b):
                        BenchmarkResultSection(record: record, result: b) {
                            showExportSheet = true
                        }
                    case let .stress(s):
                        StressResultCard(record: record, result: s) {
                            showExportSheet = true
                        }
                    case let .occupancy(o):
                        OccupancyResultCard(result: o) {
                            showExportSheet = true
                        }
                    case let .diagnostics(d):
                        DiagnosticsResultSection(result: d) {
                            showExportSheet = true
                        }
                    case let .scenarios(sc):
                        VStack(alignment: .leading, spacing: 10) {
                            Text("综合评分 \(sc.overallScore)/100")
                                .font(.title2.bold())
                                .foregroundColor(FGTheme.writeEmerald)
                            Text(sc.overallVerdict)
                                .font(.caption)
                                .foregroundColor(FGTheme.textSecondary)
                            ForEach(sc.items) { item in
                                VStack(alignment: .leading, spacing: 4) {
                                    HStack {
                                        Text(item.title)
                                            .font(.subheadline.weight(.semibold))
                                        Spacer()
                                        Text(item.primaryMetricValue)
                                            .font(.subheadline.bold().monospacedDigit())
                                            .foregroundColor(FGTheme.readCyan)
                                    }
                                    Text(item.verdict)
                                        .font(.caption)
                                        .foregroundColor(FGTheme.textSecondary)
                                }
                                .fgCard()
                            }
                        }
                    }
                }
                .padding()
            }
        }
        .navigationTitle(record.payload.categoryTitle)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .navigationBarTrailing) {
                HStack(spacing: 12) {
                    Button {
                        showExportSheet = true
                    } label: {
                        Image(systemName: "square.and.arrow.up")
                    }

                    Button(role: .destructive) {
                        appState.historyStore.deleteRecord(id: record.id)
                        dismiss()
                    } label: {
                        Image(systemName: "trash")
                            .foregroundColor(FGTheme.crimson)
                    }
                }
            }
        }
        .sheet(isPresented: $showExportSheet) {
            ExportReportSheet(record: record)
        }
    }

    private var metadataHeader: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack {
                Text(record.targetName)
                    .font(.headline)
                    .foregroundColor(FGTheme.textPrimary)
                Spacer()
                StatusPill(text: record.fileSystemType, color: FGTheme.readCyan)
            }
            Text("\(record.deviceSnapshot.modelName) · iOS \(record.deviceSnapshot.iosVersion)")
                .font(.caption)
                .foregroundColor(FGTheme.textSecondary)
            Text("测试时间：\(FGFormat.dateFull(record.timestamp)) · 空间占用 \(String(format: "%.1f%%", record.deviceSnapshot.occupancyPercent))")
                .font(.caption2.monospacedDigit())
                .foregroundColor(FGTheme.textMuted)
        }
        .fgCard(elevated: true)
    }
}
