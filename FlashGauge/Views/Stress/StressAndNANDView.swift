import SwiftUI

enum StressSubTab: String, CaseIterable, Identifiable {
    case sustained = "持续写入 & SLC"
    case occupancy = "满盘衰减模拟"
    case nand = "颗粒意识报告"

    var id: String { rawValue }
}

struct StressAndNANDView: View {
    @EnvironmentObject private var appState: AppState
    @State private var subTab: StressSubTab = .sustained
    @State private var exportRecord: HistoryRecord?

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

                        Picker("分析维度", selection: $subTab) {
                            ForEach(StressSubTab.allCases) { tab in
                                Text(tab.rawValue).tag(tab)
                            }
                        }
                        .pickerStyle(.segmented)

                        switch subTab {
                        case .sustained:
                            SustainedWriteSection(onExport: { rec in
                                exportRecord = rec
                            })
                        case .occupancy:
                            OccupancyImpactSection(onExport: { rec in
                                exportRecord = rec
                            })
                        case .nand:
                            NANDAwarenessSection(onExport: { rec in
                                exportRecord = rec
                            })
                        }
                    }
                    .padding()
                }
            }
            .navigationTitle("深度压力与介质洞察")
            .navigationBarTitleDisplayMode(.inline)
            .sheet(item: $exportRecord) { rec in
                ExportReportSheet(record: rec)
            }
        }
    }
}
