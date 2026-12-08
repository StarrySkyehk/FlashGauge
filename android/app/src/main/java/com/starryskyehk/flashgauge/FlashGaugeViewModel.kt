package com.starryskyehk.flashgauge

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.starryskyehk.flashgauge.engine.BenchmarkEngine
import com.starryskyehk.flashgauge.engine.BenchmarkProgress
import com.starryskyehk.flashgauge.engine.CancellationToken
import com.starryskyehk.flashgauge.engine.ConnectionDiagnosticsEngine
import com.starryskyehk.flashgauge.engine.DiagnosticsProgress
import com.starryskyehk.flashgauge.engine.OccupancyImpactEngine
import com.starryskyehk.flashgauge.engine.OccupancyProgress
import com.starryskyehk.flashgauge.engine.ScenarioProgress
import com.starryskyehk.flashgauge.engine.ScenarioSimulatorEngine
import com.starryskyehk.flashgauge.engine.StorageIOException
import com.starryskyehk.flashgauge.engine.StressProgress
import com.starryskyehk.flashgauge.engine.StressTestEngine
import com.starryskyehk.flashgauge.model.BenchmarkConfig
import com.starryskyehk.flashgauge.model.HistoryRecord
import com.starryskyehk.flashgauge.model.RecordPayload
import com.starryskyehk.flashgauge.model.ScenarioKind
import com.starryskyehk.flashgauge.model.StorageTarget
import com.starryskyehk.flashgauge.model.StressConfig
import com.starryskyehk.flashgauge.service.DeviceInfoService
import com.starryskyehk.flashgauge.service.DriveProfile
import com.starryskyehk.flashgauge.service.ExternalStorageManager
import com.starryskyehk.flashgauge.service.HistoryStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File

enum class ActiveTaskKind(val title: String) {
    BENCHMARK("基准测速"),
    STRESS("持续压力与颗粒探测"),
    OCCUPANCY("满盘衰减模拟"),
    DIAGNOSTICS("外设连接诊断"),
    SCENARIOS("真实场景测试")
}

class FlashGaugeViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext = application.applicationContext
    private val storageManager = ExternalStorageManager(appContext)
    private val historyStore = HistoryStore(File(appContext.filesDir, "FlashGauge/history_v1.json"))

    var targets by mutableStateOf(storageManager.targets)
        private set
    var selectedTargetId by mutableStateOf(storageManager.selectedTargetId)
        private set
    var storageStatusMessage by mutableStateOf(storageManager.lastStatusMessage)
        private set

    var activeTask by mutableStateOf<ActiveTaskKind?>(null)
        private set
    var errorMessage by mutableStateOf<String?>(null)

    var benchmarkConfig by mutableStateOf(BenchmarkConfig())
    var benchmarkProgress by mutableStateOf<BenchmarkProgress?>(null)
        private set
    var latestBenchmarkRecord by mutableStateOf<HistoryRecord?>(null)
        private set

    var stressConfig by mutableStateOf(StressConfig())
    var stressProgress by mutableStateOf<StressProgress?>(null)
        private set
    var latestStressRecord by mutableStateOf<HistoryRecord?>(null)
        private set

    var occupancyCheckpoints by mutableStateOf(setOf(70.0, 85.0, 90.0))
    var occupancyProgress by mutableStateOf<OccupancyProgress?>(null)
        private set
    var latestOccupancyRecord by mutableStateOf<HistoryRecord?>(null)
        private set

    var diagnosticsProgress by mutableStateOf<DiagnosticsProgress?>(null)
        private set
    var latestDiagnosticsRecord by mutableStateOf<HistoryRecord?>(null)
        private set

    var scenarioProgress by mutableStateOf<ScenarioProgress?>(null)
        private set
    var latestScenarioRecord by mutableStateOf<HistoryRecord?>(null)
        private set

    var historyRecords by mutableStateOf(historyStore.records)
        private set
    var driveProfiles by mutableStateOf(historyStore.driveProfiles)
        private set

    var recordForExport by mutableStateOf<HistoryRecord?>(null)

    private var currentToken: CancellationToken? = null
    private var runningJob: Job? = null

    val isBusy: Boolean get() = activeTask != null
    val selectedTarget: StorageTarget get() = storageManager.selectedTarget

    init {
        viewModelScope.launch {
            storageManager.cleanupAllOrphanedTempFiles()
            syncStorageState()
        }
    }

    private fun syncStorageState() {
        storageManager.refreshSelectedTargetMetadata()
        targets = storageManager.targets
        selectedTargetId = storageManager.selectedTargetId
        storageStatusMessage = storageManager.lastStatusMessage
    }

    private fun syncHistoryState() {
        historyRecords = historyStore.records
        driveProfiles = historyStore.driveProfiles
    }

    fun selectTarget(id: String) {
        storageManager.selectedTargetId = id
        syncStorageState()
    }

    fun addExternalTreeUri(uri: Uri) {
        storageManager.addExternalTreeUri(uri)
        syncStorageState()
    }

    fun removeExternalTarget(id: String) {
        storageManager.removeExternalTarget(id)
        syncStorageState()
    }

    fun toggleOccupancyCheckpoint(pct: Double) {
        occupancyCheckpoints = if (pct in occupancyCheckpoints) {
            occupancyCheckpoints - pct
        } else {
            occupancyCheckpoints + pct
        }
    }

    fun degradationAlertForSelected(): String? = historyStore.degradationAlert(selectedTargetId)

    fun latestStressRecordForSelected(): HistoryRecord? {
        val cur = latestStressRecord
        if (cur != null && cur.targetId == selectedTargetId) return cur
        return historyStore.latestStressRecord(selectedTargetId)
    }

    fun deleteRecord(id: String) {
        historyStore.deleteRecord(id)
        syncHistoryState()
    }

    fun clearAllHistory() {
        historyStore.clearAll()
        syncHistoryState()
    }

    fun dismissError() {
        errorMessage = null
    }

    fun cancelActiveTask() {
        currentToken?.cancel()
        runningJob?.cancel()
    }

    private fun beginTask(kind: ActiveTaskKind): CancellationToken? {
        if (activeTask != null) {
            errorMessage = "当前正在运行“${activeTask?.title}”，请先停止或等待完成。"
            return null
        }
        errorMessage = null
        val token = CancellationToken()
        currentToken = token
        activeTask = kind
        return token
    }

    private fun endTask() {
        currentToken = null
        runningJob = null
        activeTask = null
        syncStorageState()
    }

    fun startBenchmark() {
        val token = beginTask(ActiveTaskKind.BENCHMARK) ?: return
        val target = selectedTarget
        val config = benchmarkConfig

        runningJob = viewModelScope.launch {
            try {
                val (backend, meta) = storageManager.openBackend(target)
                val result = BenchmarkEngine.run(
                    backend = backend,
                    metadata = meta,
                    rawConfig = config,
                    thermalProvider = { DeviceInfoService.currentThermalLevel(appContext) },
                    token = token
                ) { progress ->
                    benchmarkProgress = progress
                }

                syncStorageState()
                val updatedMeta = selectedTarget.metadata
                val snapshot = DeviceInfoService.captureSnapshot(appContext, updatedMeta)
                val record = HistoryRecord(
                    targetId = target.id,
                    targetName = target.displayName,
                    isExternal = target.isExternal,
                    fileSystemType = updatedMeta.fileSystemType,
                    deviceSnapshot = snapshot,
                    payload = RecordPayload.Benchmark(result)
                )
                historyStore.saveRecord(record)
                syncHistoryState()
                latestBenchmarkRecord = record
            } catch (_: StorageIOException.Cancelled) {
            } catch (_: CancellationException) {
            } catch (t: Throwable) {
                errorMessage = t.message ?: "测速过程中发生未知错误"
            } finally {
                endTask()
            }
        }
    }

    fun startStressTest(overrideTargetGB: Double? = null) {
        val token = beginTask(ActiveTaskKind.STRESS) ?: return
        val target = selectedTarget
        val cfg = if (overrideTargetGB != null) stressConfig.copy(targetSizeGB = overrideTargetGB) else stressConfig
        val latestBench = historyStore.latestBenchmark(target.id)
        val baseSeqR = latestBench?.seqRead?.median
        val base4KR = latestBench?.random4KReadHighQD?.iops?.median ?: latestBench?.random4KReadQ1?.iops?.median
        val base4KW = latestBench?.random4KWriteHighQD?.iops?.median ?: latestBench?.random4KWriteQ1?.iops?.median

        runningJob = viewModelScope.launch {
            try {
                val (backend, meta) = storageManager.openBackend(target)
                val result = StressTestEngine.run(
                    backend = backend,
                    metadata = meta,
                    rawConfig = cfg,
                    baselineSeqReadMBps = baseSeqR,
                    baseline4KReadIOPS = base4KR,
                    baseline4KWriteIOPS = base4KW,
                    thermalProvider = { DeviceInfoService.currentThermalLevel(appContext) },
                    token = token
                ) { progress ->
                    stressProgress = progress
                }

                syncStorageState()
                val updatedMeta = selectedTarget.metadata
                val snapshot = DeviceInfoService.captureSnapshot(appContext, updatedMeta)
                val record = HistoryRecord(
                    targetId = target.id,
                    targetName = target.displayName,
                    isExternal = target.isExternal,
                    fileSystemType = updatedMeta.fileSystemType,
                    deviceSnapshot = snapshot,
                    payload = RecordPayload.Stress(result)
                )
                historyStore.saveRecord(record)
                syncHistoryState()
                latestStressRecord = record
            } catch (_: StorageIOException.Cancelled) {
            } catch (_: CancellationException) {
            } catch (t: Throwable) {
                errorMessage = t.message ?: "持续写入压力测试发生异常"
            } finally {
                endTask()
            }
        }
    }

    fun startOccupancyTest() {
        val token = beginTask(ActiveTaskKind.OCCUPANCY) ?: return
        val target = selectedTarget
        val checkpoints = occupancyCheckpoints.sorted()

        runningJob = viewModelScope.launch {
            try {
                val (backend, meta) = storageManager.openBackend(target)
                val result = OccupancyImpactEngine.run(
                    backend = backend,
                    metadata = meta,
                    targetCheckpoints = checkpoints,
                    thermalProvider = { DeviceInfoService.currentThermalLevel(appContext) },
                    token = token
                ) { progress ->
                    occupancyProgress = progress
                }

                syncStorageState()
                val updatedMeta = selectedTarget.metadata
                val snapshot = DeviceInfoService.captureSnapshot(appContext, updatedMeta)
                val record = HistoryRecord(
                    targetId = target.id,
                    targetName = target.displayName,
                    isExternal = target.isExternal,
                    fileSystemType = updatedMeta.fileSystemType,
                    deviceSnapshot = snapshot,
                    payload = RecordPayload.Occupancy(result)
                )
                historyStore.saveRecord(record)
                syncHistoryState()
                latestOccupancyRecord = record
            } catch (_: StorageIOException.Cancelled) {
            } catch (_: CancellationException) {
            } catch (t: Throwable) {
                errorMessage = t.message ?: "满盘衰减模拟发生异常"
            } finally {
                endTask()
            }
        }
    }

    fun startConnectionDiagnostics() {
        val token = beginTask(ActiveTaskKind.DIAGNOSTICS) ?: return
        val target = selectedTarget
        val portSpec = DeviceInfoService.hostUSBPortSpec(appContext)

        runningJob = viewModelScope.launch {
            try {
                val (backend, meta) = storageManager.openBackend(target)
                val result = ConnectionDiagnosticsEngine.run(
                    backend = backend,
                    metadata = meta,
                    hostPortSpec = portSpec,
                    thermalProvider = { DeviceInfoService.currentThermalLevel(appContext) },
                    token = token
                ) { progress ->
                    diagnosticsProgress = progress
                }

                syncStorageState()
                val updatedMeta = selectedTarget.metadata
                val snapshot = DeviceInfoService.captureSnapshot(appContext, updatedMeta)
                val record = HistoryRecord(
                    targetId = target.id,
                    targetName = target.displayName,
                    isExternal = target.isExternal,
                    fileSystemType = updatedMeta.fileSystemType,
                    deviceSnapshot = snapshot,
                    payload = RecordPayload.Diagnostics(result)
                )
                historyStore.saveRecord(record)
                syncHistoryState()
                latestDiagnosticsRecord = record
            } catch (_: StorageIOException.Cancelled) {
            } catch (_: CancellationException) {
            } catch (t: Throwable) {
                errorMessage = t.message ?: "外设连接诊断发生异常"
            } finally {
                endTask()
            }
        }
    }

    fun startScenarios(kinds: List<ScenarioKind> = ScenarioKind.entries) {
        val token = beginTask(ActiveTaskKind.SCENARIOS) ?: return
        val target = selectedTarget

        runningJob = viewModelScope.launch {
            try {
                val (backend, meta) = storageManager.openBackend(target)
                val result = ScenarioSimulatorEngine.runSuite(
                    backend = backend,
                    metadata = meta,
                    kinds = kinds,
                    token = token
                ) { progress ->
                    scenarioProgress = progress
                }

                syncStorageState()
                val updatedMeta = selectedTarget.metadata
                val snapshot = DeviceInfoService.captureSnapshot(appContext, updatedMeta)
                val record = HistoryRecord(
                    targetId = target.id,
                    targetName = target.displayName,
                    isExternal = target.isExternal,
                    fileSystemType = updatedMeta.fileSystemType,
                    deviceSnapshot = snapshot,
                    payload = RecordPayload.Scenarios(result)
                )
                historyStore.saveRecord(record)
                syncHistoryState()
                latestScenarioRecord = record
            } catch (_: StorageIOException.Cancelled) {
            } catch (_: CancellationException) {
            } catch (t: Throwable) {
                errorMessage = t.message ?: "场景测试发生异常"
            } finally {
                endTask()
            }
        }
    }
}
