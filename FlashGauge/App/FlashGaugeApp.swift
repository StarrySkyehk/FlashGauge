import SwiftUI

@main
struct FlashGaugeApp: App {
    @StateObject private var appState = AppState()

    var body: some Scene {
        WindowGroup {
            ContentView()
                .environmentObject(appState)
                .preferredColorScheme(.dark)
                .task {
                    appState.storageManager.cleanupAllOrphanedTempFiles()
                    appState.storageManager.refreshSelectedTargetMetadata()
                }
        }
    }
}
