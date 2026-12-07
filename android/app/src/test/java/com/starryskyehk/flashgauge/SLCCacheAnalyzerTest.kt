package com.starryskyehk.flashgauge

import com.starryskyehk.flashgauge.engine.SLCCacheAnalyzer
import com.starryskyehk.flashgauge.model.SpeedSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SLCCacheAnalyzerTest {
    private fun makeSamples(
        speeds: List<Double>,
        stepGB: Double = 0.25,
        thermalLevels: List<Int>? = null
    ): List<SpeedSample> = speeds.mapIndexed { idx, spd ->
        SpeedSample(
            elapsedSeconds = (idx + 1) * 0.5,
            writtenGB = (idx + 1) * stepGB,
            instantMBps = spd,
            rollingAvgMBps = spd,
            thermalLevel = thermalLevels?.getOrNull(idx) ?: 0
        )
    }

    @Test
    fun testCleanTLCExhaustionDetectionWithinOneGB() {
        val speeds = List(40) { 1800.0 } + List(80) { 550.0 }
        val analysis = SLCCacheAnalyzer.analyze(makeSamples(speeds, 0.25))
        assertTrue(analysis.exhaustionDetected)
        val point = analysis.exhaustionPointGB
        assertNotNull(point)
        assertEquals(10.0, point!!, 1.0)
        assertEquals(1800.0, analysis.slcSpeedMBps, 80.0)
        assertEquals(550.0, analysis.postCacheSpeedMBps, 50.0)
        assertTrue(analysis.dropPercent > 60.0)
    }

    @Test
    fun testNoisyCurveWithOutlierSpikeResistsFalseTrigger() {
        val pre = MutableList(24) { 950.0 }
        pre[6] = 120.0
        val post = List(36) { 90.0 }
        val analysis = SLCCacheAnalyzer.analyze(makeSamples(pre + post, 0.25))
        assertTrue(analysis.exhaustionDetected)
        assertEquals(6.0, analysis.exhaustionPointGB!!, 1.0)
        assertTrue(analysis.postCacheSpeedMBps < 140.0)
    }

    @Test
    fun testFlatSteadyCurveProducesNoCliff() {
        val speeds = (0 until 40).map { 820.0 + ((it % 3) - 1) * 12.0 }
        val analysis = SLCCacheAnalyzer.analyze(makeSamples(speeds, 0.5))
        assertFalse(analysis.exhaustionDetected)
        assertNull(analysis.exhaustionPointGB)
        assertEquals(820.0, analysis.postCacheSpeedMBps, 30.0)
    }

    @Test
    fun testThermalConfounderFlaggedNearCliff() {
        val speeds = List(20) { 1400.0 } + List(30) { 450.0 }
        val thermals = List(18) { 0 } + List(32) { 2 }
        val analysis = SLCCacheAnalyzer.analyze(makeSamples(speeds, 0.25, thermals))
        assertTrue(analysis.exhaustionDetected)
        assertTrue(analysis.thermalConfounderDetected)
    }
}
