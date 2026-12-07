import Foundation
import SwiftUI
import UIKit

enum ActiveTaskKind: String, Sendable {
    case benchmark = "基准测速"
    case stress = "持续压力与颗粒探测"
    case occupancy = "满盘衰减模拟"
    case diagnostics = "外设连接诊断"
    case scenarios = "真实场景测试"
}

@MainActor
final class AppState: ObservableObject {
    let storageManager: ExternalStorageManager
    let historyStore: HistoryStore

    // Global Execution Guard
    @Published var activeTask: ActiveTaskKind?
    @Published var errorBannerMessage: String?
    private var currentToken: CancellationToken?
    private var runningSwiftTask: Task<Void, Never>?

    // 1. Benchmark state
    @Published var benchmarkConfig: BenchmarkConfig = .default
    @Published var benchmarkProgress: BenchmarkProgress?
    @Published var latestBenchmarkRecord: HistoryRecord?

    // 2. Stress & NAND state
    @Published var stressConfig: StressConfig = .default
    @Published var stressProgress: StressProgress?
    @Published var latestStressRecord: HistoryRecord?

    // 3. Occupancy state
    @Published var occupancyCheckpoints: Set<Double> = [70, 85, 90]
    @Published var occupancyProgress: OccupancyProgress?
    @Published var latestOccupancyRecord: HistoryRecord?

    // 4. Diagnostics state
    @Published var diagnosticsProgress: DiagnosticsProgress?
    @Published var latestDiagnosticsRecord: HistoryRecord?

    // 5. Scenarios state
    @Published var scenarioProgress: ScenarioProgress?
    @Published var latestScenarioRecord: HistoryRecord?

    init() {
        self.storageManager = ExternalStorageManager()
        self.historyStore = HistoryStore()
    }

    var isBusy: Bool {
        activeTask != nil
    }

    func cancelActiveTask() {
        currentToken?.cancel()
        runningSwiftTask?.cancel()
    }

    private func beginTask(_ kind: ActiveTaskKind) -> CancellationToken? {
        guard activeTask == nil else {
            errorBannerMessage = "当前正在运行“\(activeTask?.rawValue ?? "")”，请先停止或等待完成。"
            return nil
        }
        errorBannerMessage = nil
        let token = CancellationToken()
        currentToken = token
        activeTask = kind
        UIApplication.shared.isIdleTimerDisabled = true
        return token
    }

    private func endTask() {
        UIApplication.shared.isIdleTimerDisabled = false
        currentToken = nil
        runningSwiftTask = nil
        activeTask = nil
        storageManager.refreshSelectedTargetMetadata()
    }

    // MARK: - Benchmark Runner

    func startBenchmark() {
        guard let token = beginTask(.benchmark) else { return }
        let target = storageManager.selectedTarget
        let config = benchmarkConfig

        runningSwiftTask = Task {
            defer { endTask() }
            do {
                let result = try await storageManager.withScopedAccess(to: target) { rootURL, meta in
                    try await BenchmarkEngine.run(
                        rootURL: rootURL,
                        metadata: meta,
                        config: config,
                        token: token
                    ) { progress in
                        Task { @MainActor [weak self] in
                            self?.benchmarkProgress = progress
                        }
                    }
                }

                storageManager.refreshSelectedTargetMetadata()
                let updatedMeta = storageManager.selectedTarget.metadata
                let snapshot = DeviceInfoService.captureSnapshot(for: updatedMeta)
                let record = HistoryRecord(
                    targetId: target.id,
                    targetName: target.displayName,
                    isExternal: target.isExternal,
                    fileSystemType: updatedMeta.fileSystemType,
                    deviceSnapshot: snapshot,
                    payload: .benchmark(result)
                )
                historyStore.saveRecord(record)
                latestBenchmarkRecord = record
            } catch POSIXIOError.cancelled {
                // Silent clean cancellation
            } catch is CancellationError {
                // Silent clean cancellation
            } catch {
                errorBannerMessage = error.localizedDescription
            }
        }
    }

    // MARK: - Stress & SLC / NAND Runner

    func startStressTest(overrideTargetGB: Double? = nil) {
        guard let token = beginTask(.stress) else { return }
        let target = storageManager.selectedTarget
        var cfg = stressConfig
        if let overrideTargetGB {
            cfg.targetSizeGB = overrideTargetGB
        }
        let latestBench = historyStore.latestBenchmark(for: target.id)
        let baseSeqR = latestBench?.seqRead?.median
        let base4KR = latestBench?.random4KReadHighQD?.iops.median ?? latestBench?.random4KReadQ1?.iops.median
        let base4KW = latestBench?.random4KWriteHighQD?.iops.median ?? latestBench?.random4KWriteQ1?.iops.median

        runningSwiftTask = Task {
            defer { endTask() }
            do {
                let result = try await storageManager.withScopedAccess(to: target) { rootURL, meta in
                    try await StressTestEngine.run(
                        rootURL: rootURL,
                        metadata: meta,
                        config: cfg,
                        baselineSeqReadMBps: baseSeqR,
                        baseline4KReadIOPS: base4KR,
                        baseline4KWriteIOPS: base4KW,
                        token: token
                    ) { progress in
                        Task { @MainActor [weak self] in
                            self?.stressProgress = progress
                        }
                    }
                }

                storageManager.refreshSelectedTargetMetadata()
                let updatedMeta = storageManager.selectedTarget.metadata
                let snapshot = DeviceInfoService.captureSnapshot(for: updatedMeta)
                let record = HistoryRecord(
                    targetId: target.id,
                    targetName: target.displayName,
                    isExternal: target.isExternal,
                    fileSystemType: updatedMeta.fileSystemType,
                    deviceSnapshot: snapshot,
                    payload: .stress(result)
                )
                historyStore.saveRecord(record)
                latestStressRecord = record
            } catch POSIXIOError.cancelled {
            } catch is CancellationError {
            } catch {
                errorBannerMessage = error.localizedDescription
            }
        }
    }

    // MARK: - Occupancy Impact Runner

    func startOccupancyTest() {
        guard let token = beginTask(.occupancy) else { return }
        let target = storageManager.selectedTarget
        let checkpoints = occupancyCheckpoints.sorted()

        runningSwiftTask = Task {
            defer { endTask() }
            do {
                let result = try await storageManager.withScopedAccess(to: target) { rootURL, meta in
                    try await OccupancyImpactEngine.run(
                        rootURL: rootURL,
                        metadata: meta,
                        targetCheckpoints: checkpoints,
                        token: token
                    ) { progress in
                        Task { @MainActor [weak self] in
                            self?.occupancyProgress = progress
                        }
                    }
                }

                storageManager.refreshSelectedTargetMetadata()
                let updatedMeta = storageManager.selectedTarget.metadata
                let snapshot = DeviceInfoService.captureSnapshot(for: updatedMeta)
                let record = HistoryRecord(
                    targetId: target.id,
                    targetName: target.displayName,
                    isExternal: target.isExternal,
                    fileSystemType: updatedMeta.fileSystemType,
                    deviceSnapshot: snapshot,
                    payload: .occupancy(result)
                )
                historyStore.saveRecord(record)
                latestOccupancyRecord = record
            } catch POSIXIOError.cancelled {
            } catch is CancellationError {
            } catch {
                errorBannerMessage = error.localizedDescription
            }
        }
    }

    // MARK: - External Connection Diagnostics Runner

    func startConnectionDiagnostics() {
        guard let token = beginTask(.diagnostics) else { return }
        let target = storageManager.selectedTarget
        let portSpec = DeviceInfoService.hostUSBPortSpec()

        runningSwiftTask = Task {
            defer { endTask() }
            do {
                let result = try await storageManager.withScopedAccess(to: target) { rootURL, meta in
                    try await ConnectionDiagnosticsEngine.run(
                        rootURL: rootURL,
                        metadata: meta,
                        hostPortSpec: portSpec,
                        token: token
                    ) { progress in
                        Task { @MainActor [weak self] in
                            self?.diagnosticsProgress = progress
                        }
                    }
                }

                storageManager.refreshSelectedTargetMetadata()
                let updatedMeta = storageManager.selectedTarget.metadata
                let snapshot = DeviceInfoService.captureSnapshot(for: updatedMeta)
                let record = HistoryRecord(
                    targetId: target.id,
                    targetName: target.displayName,
                    isExternal: target.isExternal,
                    fileSystemType: updatedMeta.fileSystemType,
                    deviceSnapshot: snapshot,
                    payload: .diagnostics(result)
                )
                historyStore.saveRecord(record)
                latestDiagnosticsRecord = record
            } catch POSIXIOError.cancelled {
            } catch is CancellationError {
            } catch {
                errorBannerMessage = error.localizedDescription
            }
        }
    }

    // MARK: - Scenarios Suite Runner

    func startScenarios(kinds: [ScenarioKind] = ScenarioKind.allCases) {
        guard let token = beginTask(.scenarios) else { return }
        let target = storageManager.selectedTarget

        runningSwiftTask = Task {
            defer { endTask() }
            do {
                let result = try await storageManager.withScopedAccess(to: target) { rootURL, meta in
                    try await ScenarioSimulatorEngine.runSuite(
                        rootURL: rootURL,
                        metadata: meta,
                        kinds: kinds,
                        token: token
                    ) { progress in
                        Task { @MainActor [weak self] in
                            self?.scenarioProgress = progress
                        }
                    }
                }

                storageManager.refreshSelectedTargetMetadata()
                let updatedMeta = storageManager.selectedTarget.metadata
                let snapshot = DeviceInfoService.captureSnapshot(for: updatedMeta)
                let record = HistoryRecord(
                    targetId: target.id,
                    targetName: target.displayName,
                    isExternal: target.isExternal,
                    fileSystemType: updatedMeta.fileSystemType,
                    deviceSnapshot: snapshot,
                    payload: .scenarios(result)
                )
                historyStore.saveRecord(record)
                latestScenarioRecord = record
            } catch POSIXIOError.cancelled {
            } catch is CancellationError {
            } catch {
                errorBannerMessage = error.localizedDescription
            }
        }
    }
}
