import SwiftUI

struct ContentView: View {
    @EnvironmentObject private var appState: AppState
    @State private var selectedTab: Int = 0

    var body: some View {
        TabView(selection: $selectedTab) {
            BenchmarkView()
                .tabItem {
                    Label("测速", systemImage: "gauge.with.dots.needle.67percent")
                }
                .tag(0)

            StressAndNANDView()
                .tabItem {
                    Label("深度压力", systemImage: "flame.fill")
                }
                .tag(1)

            ConnectionDiagnosticsView()
                .tabItem {
                    Label("外设诊断", systemImage: "cable.connector")
                }
                .tag(2)

            ScenarioSuiteView()
                .tabItem {
                    Label("场景模拟", systemImage: "play.rectangle.on.rectangle.fill")
                }
                .tag(3)

            HistoryAndProfilesView()
                .tabItem {
                    Label("档案历史", systemImage: "chart.xyaxis.line")
                }
                .tag(4)
        }
        .tint(FGTheme.readCyan)
        .alert("操作提示", isPresented: Binding(
            get: { appState.errorBannerMessage != nil },
            set: { if !$0 { appState.errorBannerMessage = nil } }
        )) {
            Button("确定", role: .cancel) {
                appState.errorBannerMessage = nil
            }
        } message: {
            Text(appState.errorBannerMessage ?? "")
        }
    }
}
