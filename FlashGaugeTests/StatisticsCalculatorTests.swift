import XCTest
@testable import FlashGauge

final class StatisticsCalculatorTests: XCTestCase {
    func testOddAndEvenMediansAndSummary() {
        let odd = StatisticsCalculator.summarize([100, 300, 200, 500, 400])
        XCTAssertEqual(odd.median, 300, accuracy: 0.001)
        XCTAssertEqual(odd.min, 100, accuracy: 0.001)
        XCTAssertEqual(odd.max, 500, accuracy: 0.001)
        XCTAssertEqual(odd.mean, 300, accuracy: 0.001)
        XCTAssertEqual(odd.iqr, 200, accuracy: 0.001)

        let even = StatisticsCalculator.summarize([100, 400, 200, 300])
        XCTAssertEqual(even.median, 250, accuracy: 0.001)
    }

    func testStabilityRatingsAcrossVarianceTiers() {
        let excellent = StatisticsCalculator.summarize([1000, 1015, 995, 1005, 1010, 990])
        XCTAssertEqual(excellent.stability, .excellent)
        XCTAssertLessThan(excellent.cvPercent, 5.0)

        let good = StatisticsCalculator.summarize([1000, 920, 1080, 960, 1040, 1000])
        XCTAssertEqual(good.stability, .good)

        let moderate = StatisticsCalculator.summarize([1000, 750, 950, 700, 920, 800])
        XCTAssertEqual(moderate.stability, .moderate)

        let unstable = StatisticsCalculator.summarize([1200, 400, 1100, 350, 900, 300])
        XCTAssertEqual(unstable.stability, .unstable)
    }

    func testLatencyPercentiles() {
        let values = (1...100).map { Double($0) * 10.0 } // 10..1000 us
        let stats = StatisticsCalculator.latencyStats(fromMicroseconds: values)
        XCTAssertEqual(stats.avgUs, 505, accuracy: 0.1)
        XCTAssertEqual(stats.p50Us, 505, accuracy: 5.0)
        XCTAssertEqual(stats.p95Us, 950.5, accuracy: 5.0)
        XCTAssertEqual(stats.p99Us, 990.1, accuracy: 5.0)
        XCTAssertEqual(stats.maxUs, 1000, accuracy: 0.1)
    }

    func testThermalVarianceDiagnosisMentionsThermalThrottle() {
        let unstable = StatisticsCalculator.summarize([1500, 1450, 900, 700])
        let diag = StatisticsCalculator.diagnoseVariance(
            primarySummary: unstable,
            secondarySummary: nil,
            initialThermal: 0,
            peakThermal: 3
        )
        XCTAssertTrue(diag.contains("热") || diag.contains("SLC"))
    }
}
