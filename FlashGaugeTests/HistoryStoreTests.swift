import XCTest
@testable import FlashGauge

final class HistoryStoreTests: XCTestCase {
    @MainActor
    func testSaveReloadAndProfileAggregationAcrossAllPayloadTypes() throws {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("FGHistoryTest_\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: dir) }

        let fileURL = dir.appendingPathComponent("history_test.json")
        let store = HistoryStore(storeFileURL: fileURL)

        let snap = DeviceSnapshot(
            modelIdentifier: "iPhone17,2",
            modelName: "iPhone 16 Pro Max",
            hostPortSpec: .usbC3Gen2,
            iosVersion: "18.2",
            totalCapacityBytes: 256_000_000_000,
            availableCapacityBytes: 120_000_000_000,
            occupancyPercent: 53.1,
            batteryLevel: 0.85,
            thermalLevel: 0
        )

        let seqSummary = StatisticsCalculator.summarize([1820, 1850, 1840])
        let r4k = Random4KMetric(
            queueDepth: 8,
            iops: StatisticsCalculator.summarize([41000, 42000, 41500]),
            mbps: StatisticsCalculator.summarize([160, 164, 162]),
            latency: LatencyStats(avgUs: 190, p50Us: 180, p95Us: 290, p99Us: 410, maxUs: 920)
        )
        let benchRecord = HistoryRecord(
            targetId: "internal",
            targetName: "内置存储",
            isExternal: false,
            fileSystemType: "APFS",
            deviceSnapshot: snap,
            payload: .benchmark(BenchmarkRunResult(
                config: .default,
                seqWrite: seqSummary,
                seqRead: seqSummary,
                random4KWriteQ1: r4k,
                random4KReadQ1: r4k,
                stabilityDiagnosis: "稳定",
                totalDurationSeconds: 12.4
            ))
        )

        let slc = SLCCacheAnalysis(
            exhaustionDetected: true,
            exhaustionPointGB: 14.5,
            slcSpeedMBps: 980,
            postCacheSpeedMBps: 420,
            dropPercent: 57.1,
            secondaryCliffGB: nil,
            secondaryPostSpeedMBps: nil,
            varianceReduction: 0.88,
            thermalConfounderDetected: false,
            summary: "SLC 14.5 GB",
            recommendation: "OK"
        )
        let nand = NANDTypeInferencer.infer(
            slcAnalysis: slc,
            totalWrittenGB: 20,
            seqReadMBps: 1020,
            random4KWriteIOPS: 12000,
            random4KReadIOPS: 18000,
            freeCapacityGB: 120,
            isExternal: true,
            fileSystemType: "exFAT"
        )
        let stressRecord = HistoryRecord(
            targetId: "ext:ssd1",
            targetName: "Samsung T7",
            isExternal: true,
            fileSystemType: "exFAT",
            deviceSnapshot: snap,
            payload: .stress(StressTestResult(
                config: .default,
                samples: [SpeedSample(elapsedSeconds: 1.0, writtenGB: 1.0, instantMBps: 980, rollingAvgMBps: 980)],
                totalWrittenGB: 20,
                durationSeconds: 38,
                peakMBps: 990,
                averageMBps: 526,
                minMBps: 410,
                peakThermalLevel: 1,
                stoppedForThermal: false,
                slcAnalysis: slc,
                nandReport: nand
            ))
        )

        store.saveRecord(benchRecord)
        store.saveRecord(stressRecord)

        let reloaded = HistoryStore(storeFileURL: fileURL)
        XCTAssertEqual(reloaded.records.count, 2)
        XCTAssertEqual(reloaded.driveProfiles.count, 2)

        let extProfile = try XCTUnwrap(reloaded.driveProfiles.first(where: { $0.id == "ext:ssd1" }))
        XCTAssertEqual(extProfile.latestNANDType, .mainstreamTLC)
        XCTAssertEqual(extProfile.latestPostCacheMBps ?? 0, 420, accuracy: 0.1)

        // Verify Markdown & CSV export generate valid content
        let md = ReportExporter.exportMarkdown(record: benchRecord)
        XCTAssertTrue(md.contains("FlashGauge"))
        let csvURL = try ReportExporter.exportCSV(record: stressRecord)
        XCTAssertTrue(FileManager.default.fileExists(atPath: csvURL.path))
    }
}
