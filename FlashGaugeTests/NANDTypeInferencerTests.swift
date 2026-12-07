import XCTest
@testable import FlashGauge

final class NANDTypeInferencerTests: XCTestCase {
    func testHighEndTLCClassification() {
        let slc = SLCCacheAnalysis(
            exhaustionDetected: true,
            exhaustionPointGB: 18.0,
            slcSpeedMBps: 1450,
            postCacheSpeedMBps: 980,
            dropPercent: 32.4,
            secondaryCliffGB: nil,
            secondaryPostSpeedMBps: nil,
            varianceReduction: 0.85,
            thermalConfounderDetected: false,
            summary: "",
            recommendation: ""
        )
        let report = NANDTypeInferencer.infer(
            slcAnalysis: slc,
            totalWrittenGB: 30.0,
            seqReadMBps: 2100,
            random4KWriteIOPS: 24000,
            random4KReadIOPS: 35000,
            freeCapacityGB: 120,
            isExternal: false,
            fileSystemType: "APFS"
        )
        XCTAssertEqual(report.inferredType, .highEndTLC)
        XCTAssertTrue(report.proResReadiness.supports4K60)
        XCTAssertTrue(report.proResReadiness.supports4K120)
    }

    func testQLCCollapseClassificationAndProResRejection() {
        let slc = SLCCacheAnalysis(
            exhaustionDetected: true,
            exhaustionPointGB: 12.0,
            slcSpeedMBps: 920,
            postCacheSpeedMBps: 78,
            dropPercent: 91.5,
            secondaryCliffGB: 20.0,
            secondaryPostSpeedMBps: 52,
            varianceReduction: 0.94,
            thermalConfounderDetected: false,
            summary: "",
            recommendation: ""
        )
        let report = NANDTypeInferencer.infer(
            slcAnalysis: slc,
            totalWrittenGB: 28.0,
            seqReadMBps: 960,
            random4KWriteIOPS: 4200,
            random4KReadIOPS: 8500,
            freeCapacityGB: 80,
            isExternal: true,
            fileSystemType: "exFAT"
        )
        XCTAssertEqual(report.inferredType, .qlc)
        XCTAssertFalse(report.proResReadiness.supports4K60)
        XCTAssertFalse(report.proResReadiness.supports4K30)
        XCTAssertGreaterThanOrEqual(report.recommendedFreeSpacePercent, 25)
    }

    func testUSB2ExternalDriveClassifiedAsInterfaceLimitedNotQLC() {
        let slc = SLCCacheAnalysis(
            exhaustionDetected: false,
            exhaustionPointGB: nil,
            slcSpeedMBps: 36,
            postCacheSpeedMBps: 35,
            dropPercent: 2.8,
            secondaryCliffGB: nil,
            secondaryPostSpeedMBps: nil,
            varianceReduction: 0.0,
            thermalConfounderDetected: false,
            summary: "",
            recommendation: ""
        )
        let report = NANDTypeInferencer.infer(
            slcAnalysis: slc,
            totalWrittenGB: 5.0,
            seqReadMBps: 39,
            random4KWriteIOPS: 350,
            random4KReadIOPS: 520,
            freeCapacityGB: 50,
            isExternal: true,
            fileSystemType: "exFAT"
        )
        XCTAssertEqual(report.inferredType, .interfaceLimited)
    }
}
