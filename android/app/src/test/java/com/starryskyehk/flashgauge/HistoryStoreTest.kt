package com.starryskyehk.flashgauge

import com.starryskyehk.flashgauge.engine.NandTypeInferencer
import com.starryskyehk.flashgauge.engine.StatisticsCalculator
import com.starryskyehk.flashgauge.model.BenchmarkConfig
import com.starryskyehk.flashgauge.model.BenchmarkRunResult
import com.starryskyehk.flashgauge.model.DeviceSnapshot
import com.starryskyehk.flashgauge.model.HistoryRecord
import com.starryskyehk.flashgauge.model.HostUSBPortSpec
import com.starryskyehk.flashgauge.model.InferredNANDType
import com.starryskyehk.flashgauge.model.LatencyStats
import com.starryskyehk.flashgauge.model.Random4KMetric
import com.starryskyehk.flashgauge.model.RecordPayload
import com.starryskyehk.flashgauge.model.SLCCacheAnalysis
import com.starryskyehk.flashgauge.model.SpeedSample
import com.starryskyehk.flashgauge.model.StressConfig
import com.starryskyehk.flashgauge.model.StressTestResult
import com.starryskyehk.flashgauge.service.HistoryStore
import com.starryskyehk.flashgauge.service.ReportExporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class HistoryStoreTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun testSaveReloadProfilesAndExports() {
        val file = File(tempFolder.newFolder("hist"), "history_test.json")
        val store = HistoryStore(file)

        val snap = DeviceSnapshot(
            modelIdentifier = "pixel9pro",
            modelName = "Google Pixel 9 Pro",
            hostPortSpec = HostUSBPortSpec.USB3_GEN2,
            androidVersion = "15 (API 35)",
            totalCapacityBytes = 256_000_000_000L,
            availableCapacityBytes = 120_000_000_000L,
            occupancyPercent = 53.1,
            batteryLevel = 0.85f,
            batteryTempCelsius = 31.2f,
            thermalLevel = 0
        )

        val seqSum = StatisticsCalculator.summarize(listOf(3420.0, 3450.0, 3440.0))
        val r4k = Random4KMetric(
            queueDepth = 8,
            iops = StatisticsCalculator.summarize(listOf(72000.0, 73500.0, 72800.0)),
            mbps = StatisticsCalculator.summarize(listOf(281.0, 287.0, 284.0)),
            latency = LatencyStats(110.0, 102.0, 190.0, 260.0, 620.0)
        )
        val benchRec = HistoryRecord(
            targetId = "internal",
            targetName = "手机内置存储",
            isExternal = false,
            fileSystemType = "F2FS",
            deviceSnapshot = snap,
            payload = RecordPayload.Benchmark(
                BenchmarkRunResult(
                    config = BenchmarkConfig(),
                    seqWrite = seqSum,
                    seqRead = seqSum,
                    random4KWriteQ1 = r4k,
                    random4KReadQ1 = r4k,
                    stabilityDiagnosis = "极稳",
                    totalDurationSeconds = 9.5
                )
            )
        )

        val slc = SLCCacheAnalysis(
            exhaustionDetected = true,
            exhaustionPointGB = 14.5,
            slcSpeedMBps = 980.0,
            postCacheSpeedMBps = 420.0,
            dropPercent = 57.1,
            varianceReduction = 0.88,
            thermalConfounderDetected = false,
            summary = "SLC 14.5 GB",
            recommendation = "OK"
        )
        val nand = NandTypeInferencer.infer(
            slcAnalysis = slc,
            totalWrittenGB = 20.0,
            seqReadMBps = 1020.0,
            random4KWriteIOPS = 12000.0,
            random4KReadIOPS = 18000.0,
            freeCapacityGB = 120.0,
            isExternal = true,
            fileSystemType = "exFAT"
        )
        val stressRec = HistoryRecord(
            targetId = "ext:ssd1",
            targetName = "Samsung T7",
            isExternal = true,
            fileSystemType = "exFAT",
            deviceSnapshot = snap,
            payload = RecordPayload.Stress(
                StressTestResult(
                    config = StressConfig(),
                    samples = listOf(SpeedSample(elapsedSeconds = 1.0, writtenGB = 1.0, instantMBps = 980.0, rollingAvgMBps = 980.0)),
                    totalWrittenGB = 20.0,
                    durationSeconds = 38.0,
                    peakMBps = 990.0,
                    averageMBps = 526.0,
                    minMBps = 410.0,
                    peakThermalLevel = 1,
                    stoppedForThermal = false,
                    slcAnalysis = slc,
                    nandReport = nand
                )
            )
        )

        store.saveRecord(benchRec)
        store.saveRecord(stressRec)

        val reloaded = HistoryStore(file)
        assertEquals(2, reloaded.records.size)
        assertEquals(2, reloaded.driveProfiles.size)

        val extProfile = reloaded.driveProfiles.firstOrNull { it.id == "ext:ssd1" }
        assertNotNull(extProfile)
        assertEquals(InferredNANDType.MAINSTREAM_TLC, extProfile!!.latestNANDType)
        assertEquals(420.0, extProfile.latestPostCacheMBps!!, 0.1)

        val md = ReportExporter.exportMarkdown(benchRec)
        assertTrue(md.contains("FlashGauge Android"))
        val csv = ReportExporter.buildCsvString(stressRec)
        assertTrue(csv.contains("Elapsed_Sec,Written_GB"))
    }
}
