import XCTest
@testable import FlashGauge

final class SLCCacheAnalyzerTests: XCTestCase {
    private func makeSamples(
        speeds: [Double],
        stepGB: Double = 0.25,
        thermalLevels: [Int]? = nil
    ) -> [SpeedSample] {
        speeds.enumerated().map { idx, spd in
            let written = Double(idx + 1) * stepGB
            return SpeedSample(
                elapsedSeconds: Double(idx + 1) * 0.5,
                writtenGB: written,
                instantMBps: spd,
                rollingAvgMBps: spd,
                thermalLevel: thermalLevels?[idx] ?? 0
            )
        }
    }

    func testCleanTLCExhaustionDetectionWithinOneGB() {
        // 10 GB SLC @ ~1800 MB/s (40 samples * 0.25 GB), then 20 GB post-cache @ ~550 MB/s
        var speeds = Array(repeating: 1800.0, count: 40)
        speeds.append(contentsOf: Array(repeating: 550.0, count: 80))
        let samples = makeSamples(speeds: speeds, stepGB: 0.25)

        let analysis = SLCCacheAnalyzer.analyze(samples: samples)
        XCTAssertTrue(analysis.exhaustionDetected)
        let point = try! XCTUnwrap(analysis.exhaustionPointGB)
        XCTAssertEqual(point, 10.0, accuracy: 1.0)
        XCTAssertEqual(analysis.slcSpeedMBps, 1800.0, accuracy: 80.0)
        XCTAssertEqual(analysis.postCacheSpeedMBps, 550.0, accuracy: 50.0)
        XCTAssertGreaterThan(analysis.dropPercent, 60.0)
    }

    func testNoisyCurveWithTransientOutlierSpikeDoesNotFalselyTriggerEarly() {
        // 6 GB @ ~950 MB/s with a single 1-sample spike down to 120 MB/s at 1.5 GB, then cliff at 6 GB -> 90 MB/s
        var speeds = Array(repeating: 950.0, count: 24)
        speeds[6] = 120.0 // transient GC glitch smoothed by moving median
        speeds.append(contentsOf: Array(repeating: 90.0, count: 36))
        let samples = makeSamples(speeds: speeds, stepGB: 0.25)

        let analysis = SLCCacheAnalyzer.analyze(samples: samples)
        XCTAssertTrue(analysis.exhaustionDetected)
        let point = try! XCTUnwrap(analysis.exhaustionPointGB)
        XCTAssertEqual(point, 6.0, accuracy: 1.0)
        XCTAssertLessThan(analysis.postCacheSpeedMBps, 140.0)
    }

    func testFlatSteadyCurveProducesNoExhaustionCliff() {
        let speeds = (0..<40).map { idx in 820.0 + Double((idx % 3) - 1) * 12.0 }
        let samples = makeSamples(speeds: speeds, stepGB: 0.5)

        let analysis = SLCCacheAnalyzer.analyze(samples: samples)
        XCTAssertFalse(analysis.exhaustionDetected)
        XCTAssertNil(analysis.exhaustionPointGB)
        XCTAssertEqual(analysis.postCacheSpeedMBps, 820.0, accuracy: 30.0)
    }

    func testThermalConfounderFlaggedNearCliff() {
        var speeds = Array(repeating: 1400.0, count: 20)
        speeds.append(contentsOf: Array(repeating: 450.0, count: 30))
        var thermals = Array(repeating: 0, count: 18)
        thermals.append(contentsOf: Array(repeating: 2, count: 32))
        let samples = makeSamples(speeds: speeds, stepGB: 0.25, thermalLevels: thermals)

        let analysis = SLCCacheAnalyzer.analyze(samples: samples)
        XCTAssertTrue(analysis.exhaustionDetected)
        XCTAssertTrue(analysis.thermalConfounderDetected)
    }
}
