package com.starryskyehk.flashgauge

import com.starryskyehk.flashgauge.engine.StatisticsCalculator
import com.starryskyehk.flashgauge.model.StabilityRating
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StatisticsCalculatorTest {
    @Test
    fun testOddAndEvenMediansAndSummary() {
        val odd = StatisticsCalculator.summarize(listOf(100.0, 300.0, 200.0, 500.0, 400.0))
        assertEquals(300.0, odd.median, 0.001)
        assertEquals(100.0, odd.min, 0.001)
        assertEquals(500.0, odd.max, 0.001)
        assertEquals(300.0, odd.mean, 0.001)
        assertEquals(200.0, odd.iqr, 0.001)

        val even = StatisticsCalculator.summarize(listOf(100.0, 400.0, 200.0, 300.0))
        assertEquals(250.0, even.median, 0.001)
    }

    @Test
    fun testStabilityRatingsAcrossVarianceTiers() {
        val excellent = StatisticsCalculator.summarize(listOf(1000.0, 1015.0, 995.0, 1005.0, 1010.0, 990.0))
        assertEquals(StabilityRating.EXCELLENT, excellent.stability)
        assertTrue(excellent.cvPercent < 5.0)

        val good = StatisticsCalculator.summarize(listOf(1000.0, 920.0, 1080.0, 960.0, 1040.0, 1000.0))
        assertEquals(StabilityRating.GOOD, good.stability)

        val moderate = StatisticsCalculator.summarize(listOf(1000.0, 750.0, 950.0, 700.0, 920.0, 800.0))
        assertEquals(StabilityRating.MODERATE, moderate.stability)

        val unstable = StatisticsCalculator.summarize(listOf(1200.0, 400.0, 1100.0, 350.0, 900.0, 300.0))
        assertEquals(StabilityRating.UNSTABLE, unstable.stability)
    }

    @Test
    fun testLatencyPercentiles() {
        val values = (1..100).map { it * 10.0 }
        val stats = StatisticsCalculator.latencyStats(values)
        assertEquals(505.0, stats.avgUs, 0.1)
        assertEquals(505.0, stats.p50Us, 5.0)
        assertEquals(950.5, stats.p95Us, 5.0)
        assertEquals(990.1, stats.p99Us, 5.0)
        assertEquals(1000.0, stats.maxUs, 0.1)
    }

    @Test
    fun testThermalVarianceDiagnosis() {
        val unstable = StatisticsCalculator.summarize(listOf(1500.0, 1450.0, 900.0, 700.0))
        val diag = StatisticsCalculator.diagnoseVariance(unstable, null, initialThermal = 0, peakThermal = 3)
        assertTrue(diag.contains("热") || diag.contains("SLC"))
    }
}
