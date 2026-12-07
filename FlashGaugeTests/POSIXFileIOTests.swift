import XCTest
@testable import FlashGauge

final class POSIXFileIOTests: XCTestCase {
    private var sandboxRoot: URL!

    override func setUpWithError() throws {
        sandboxRoot = FileManager.default.temporaryDirectory
            .appendingPathComponent("FlashGaugeTests_\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: sandboxRoot, withIntermediateDirectories: true)
    }

    override func tearDownWithError() throws {
        if let root = sandboxRoot {
            try? FileManager.default.removeItem(at: root)
        }
    }

    func testAlignedBufferProducesNonZeroHighEntropyData() {
        let buf = AlignedBuffer(byteCount: 16384)
        buf.fillHighEntropy(seed: 0x1234_5678_9ABC_DEF0)
        buf.stampPageSalts(baseCounter: 42)

        let bytes = UnsafeBufferPointer(start: buf.rawPointer.assumingMemoryBound(to: UInt8.self), count: 16384)
        let nonZeroCount = bytes.filter { $0 != 0 }.count
        XCTAssertGreaterThan(nonZeroCount, 15000)

        let firstPageSalt = buf.rawPointer.load(fromByteOffset: 0, as: UInt64.self)
        let secondPageSalt = buf.rawPointer.load(fromByteOffset: 4096, as: UInt64.self)
        XCTAssertNotEqual(firstPageSalt, secondPageSalt)
    }

    func testSequentialWriteReadAndRandom4KWithCleanup() async throws {
        let config = BenchmarkConfig(
            workload: .fullSuite,
            direction: .writeAndRead,
            sequentialFileSizeMB: 16,
            sequentialBlockSizeKB: 1024,
            randomFileSizeMB: 32,
            randomBlockSizeBytes: 4096,
            randomQueueDepth: 2,
            runHighQDComparison: false,
            randomDurationSeconds: 2.0,
            repeatCount: 2,
            warmupPass: false,
            cooldownSeconds: 0.0,
            bypassPageCache: true,
            syncPolicy: .fsyncEnd
        )

        let cap = POSIXFileIO.capacityInfo(at: sandboxRoot)
        let meta = VolumeMetadata(
            name: "TestSandbox",
            fileSystemType: POSIXFileIO.fileSystemType(at: sandboxRoot),
            totalBytes: cap.totalBytes,
            availableBytes: cap.availableBytes,
            usedBytes: max(0, cap.totalBytes - cap.availableBytes),
            occupancyPercent: 25.0,
            isInternal: true,
            isRemovable: false,
            isReadOnly: false,
            maxFileSizeBytes: nil,
            volumeUUID: nil
        )

        let token = CancellationToken()
        let result = try await BenchmarkEngine.run(
            rootURL: sandboxRoot,
            metadata: meta,
            config: config,
            token: token,
            onProgress: { _ in }
        )

        XCTAssertNotNil(result.seqWrite)
        XCTAssertNotNil(result.seqRead)
        XCTAssertNotNil(result.random4KWriteQ1)
        XCTAssertNotNil(result.random4KReadQ1)
        XCTAssertGreaterThan(result.seqWrite?.median ?? 0, 0)
        XCTAssertGreaterThan(result.random4KReadQ1?.iops.median ?? 0, 0)

        // Verify zero temp files remain after completion
        let tempDir = sandboxRoot.appendingPathComponent(POSIXFileIO.tempDirectoryName)
        XCTAssertFalse(FileManager.default.fileExists(atPath: tempDir.path))
    }
}
