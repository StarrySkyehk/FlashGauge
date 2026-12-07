package com.starryskyehk.flashgauge

import com.starryskyehk.flashgauge.engine.NandTypeInferencer
import com.starryskyehk.flashgauge.model.InferredNANDType
import com.starryskyehk.flashgauge.model.SLCCacheAnalysis
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NandTypeInferencerTest {
    @Test
    fun testHighEndTLCClassification() {
        val slc = SLCCacheAnalysis(
            exhaustionDetected = true,
            exhaustionPointGB = 18.0,
            slcSpeedMBps = 1450.0,
            postCacheSpeedMBps = 980.0,
            dropPercent = 32.4,
            varianceReduction = 0.85,
            thermalConfounderDetected = false,
            summary = "",
            recommendation = ""
        )
        val report = NandTypeInferencer.infer(
            slcAnalysis = slc,
            totalWrittenGB = 30.0,
            seqReadMBps = 2100.0,
            random4KWriteIOPS = 24000.0,
            random4KReadIOPS = 35000.0,
            freeCapacityGB = 120.0,
            isExternal = false,
            fileSystemType = "F2FS"
        )
        assertEquals(InferredNANDType.HIGH_END_TLC, report.inferredType)
        assertTrue(report.videoReadiness.supports4K60)
        assertTrue(report.videoReadiness.supports4K120OrRaw)
    }

    @Test
    fun testQLCCollapseClassification() {
        val slc = SLCCacheAnalysis(
            exhaustionDetected = true,
            exhaustionPointGB = 12.0,
            slcSpeedMBps = 920.0,
            postCacheSpeedMBps = 78.0,
            dropPercent = 91.5,
            secondaryCliffGB = 20.0,
            secondaryPostSpeedMBps = 52.0,
            varianceReduction = 0.94,
            thermalConfounderDetected = false,
            summary = "",
            recommendation = ""
        )
        val report = NandTypeInferencer.infer(
            slcAnalysis = slc,
            totalWrittenGB = 28.0,
            seqReadMBps = 960.0,
            random4KWriteIOPS = 4200.0,
            random4KReadIOPS = 8500.0,
            freeCapacityGB = 80.0,
            isExternal = true,
            fileSystemType = "exFAT"
        )
        assertEquals(InferredNANDType.QLC, report.inferredType)
        assertFalse(report.videoReadiness.supports4K60)
        assertFalse(report.videoReadiness.supports4K30)
        assertTrue(report.recommendedFreeSpacePercent >= 25)
    }

    @Test
    fun testUSB2ExternalDriveClassifiedAsInterfaceLimited() {
        val slc = SLCCacheAnalysis(
            exhaustionDetected = false,
            exhaustionPointGB = null,
            slcSpeedMBps = 36.0,
            postCacheSpeedMBps = 35.0,
            dropPercent = 2.8,
            varianceReduction = 0.0,
            thermalConfounderDetected = false,
            summary = "",
            recommendation = ""
        )
        val report = NandTypeInferencer.infer(
            slcAnalysis = slc,
            totalWrittenGB = 5.0,
            seqReadMBps = 39.0,
            random4KWriteIOPS = 350.0,
            random4KReadIOPS = 520.0,
            freeCapacityGB = 50.0,
            isExternal = true,
            fileSystemType = "exFAT"
        )
        assertEquals(InferredNANDType.INTERFACE_LIMITED, report.inferredType)
    }
}
