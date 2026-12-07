import Darwin
import Foundation

enum POSIXIOError: LocalizedError, Sendable {
    case openFailed(path: String, errnoCode: Int32)
    case ioFailed(operation: String, errnoCode: Int32)
    case insufficientSpace(requiredBytes: Int64, availableBytes: Int64)
    case readOnlyVolume
    case invalidConfiguration(String)
    case cancelled

    var errorDescription: String? {
        switch self {
        case let .openFailed(path, code):
            let msg = String(cString: strerror(code))
            return "无法打开文件 \(URL(fileURLWithPath: path).lastPathComponent)：\(msg) (errno=\(code))"
        case let .ioFailed(op, code):
            let msg = String(cString: strerror(code))
            return "文件 \(op) 失败：\(msg) (errno=\(code))"
        case let .insufficientSpace(req, avail):
            let reqGB = String(format: "%.2f GB", Double(req) / 1_000_000_000.0)
            let availGB = String(format: "%.2f GB", Double(avail) / 1_000_000_000.0)
            return "可用空间不足：需要 \(reqGB)，当前安全可用空间为 \(availGB)"
        case .readOnlyVolume:
            return "目标卷为只读文件系统（例如原生 NTFS），无法执行写入测试"
        case let .invalidConfiguration(reason):
            return "测试参数无效：\(reason)"
        case .cancelled:
            return "测试已取消"
        }
    }
}

struct SplitMix64: Sendable {
    private var state: UInt64

    init(seed: UInt64 = 0x9E37_79B9_7F4A_7C15) {
        self.state = seed == 0 ? 0x9E37_79B9_7F4A_7C15 : seed
    }

    mutating func next() -> UInt64 {
        state &+= 0x9E37_79B9_7F4A_7C15
        var z = state
        z = (z ^ (z >> 30)) &* 0xBF58_476D_1CE4_E5B9
        z = (z ^ (z >> 27)) &* 0x94D0_49BB_1331_11EB
        return z ^ (z >> 31)
    }

    mutating func nextInt(upperBound: Int) -> Int {
        guard upperBound > 1 else { return 0 }
        return Int(next() % UInt64(upperBound))
    }
}

final class AlignedBuffer {
    let rawPointer: UnsafeMutableRawPointer
    let byteCount: Int

    init(byteCount: Int, alignment: Int = 4096) {
        let safeCount = max(byteCount, 4096)
        self.byteCount = safeCount
        self.rawPointer = UnsafeMutableRawPointer.allocate(byteCount: safeCount, alignment: alignment)
        self.rawPointer.initializeMemory(as: UInt8.self, repeating: 0xA5, count: safeCount)
    }

    deinit {
        rawPointer.deallocate()
    }

    func fillHighEntropy(seed: UInt64) {
        var prng = SplitMix64(seed: seed)
        let wordCount = byteCount / MemoryLayout<UInt64>.size
        let words = rawPointer.bindMemory(to: UInt64.self, capacity: wordCount)
        for i in 0..<wordCount {
            words[i] = prng.next()
        }
        let remainderStart = wordCount * MemoryLayout<UInt64>.size
        if remainderStart < byteCount {
            var val = prng.next()
            withUnsafeBytes(of: &val) { src in
                for j in 0..<(byteCount - remainderStart) {
                    rawPointer.storeBytes(of: src[j], toByteOffset: remainderStart + j, as: UInt8.self)
                }
            }
        }
    }

    /// Stamp unique counter into every 4KB page header so flash controllers cannot deduplicate identical blocks.
    func stampPageSalts(baseCounter: UInt64) {
        let stride = 4096
        var page = 0
        while page * stride + MemoryLayout<UInt64>.size <= byteCount {
            let value = baseCounter &+ UInt64(page) &* 0x9E37_79B9_7F4A_7C15
            rawPointer.storeBytes(of: value, toByteOffset: page * stride, as: UInt64.self)
            page += 1
        }
    }
}

enum POSIXFileIO {
    static let tempDirectoryName = ".FlashGaugeTemp"
    static let tempFilePrefix = "fg_"

    static func monotonicNanoseconds() -> UInt64 {
        DispatchTime.now().uptimeNanoseconds
    }

    static func openFile(
        path: String,
        flags: Int32,
        noCache: Bool = true,
        disableReadAhead: Bool = true
    ) throws -> Int32 {
        let fd = Darwin.open(path, flags, mode_t(S_IRUSR | S_IWUSR))
        guard fd >= 0 else {
            throw POSIXIOError.openFailed(path: path, errnoCode: errno)
        }
        if noCache {
            _ = Darwin.fcntl(fd, F_NOCACHE, 1)
        }
        if disableReadAhead {
            _ = Darwin.fcntl(fd, F_RDAHEAD, 0)
        }
        return fd
    }

    static func closeFile(_ fd: Int32) {
        if fd >= 0 {
            _ = Darwin.close(fd)
        }
    }

    static func syncFile(fd: Int32, policy: SyncPolicy) throws {
        switch policy {
        case .none:
            return
        case .fsyncEnd, .fsyncPerChunk:
            if Darwin.fsync(fd) != 0 {
                throw POSIXIOError.ioFailed(operation: "fsync", errnoCode: errno)
            }
        case .fullFsyncEnd:
            if Darwin.fcntl(fd, F_FULLFSYNC) != 0 {
                if Darwin.fsync(fd) != 0 {
                    throw POSIXIOError.ioFailed(operation: "F_FULLFSYNC/fsync", errnoCode: errno)
                }
            }
        }
    }

    static func writeAll(fd: Int32, buffer: UnsafeRawPointer, count: Int) throws {
        var totalWritten = 0
        while totalWritten < count {
            let n = Darwin.write(fd, buffer.advanced(by: totalWritten), count - totalWritten)
            if n > 0 {
                totalWritten += n
            } else if n < 0 && errno == EINTR {
                continue
            } else {
                throw POSIXIOError.ioFailed(operation: "write", errnoCode: errno)
            }
        }
    }

    static func readAll(fd: Int32, buffer: UnsafeMutableRawPointer, count: Int) throws -> Int {
        var totalRead = 0
        while totalRead < count {
            let n = Darwin.read(fd, buffer.advanced(by: totalRead), count - totalRead)
            if n > 0 {
                totalRead += n
            } else if n == 0 {
                break
            } else if errno == EINTR {
                continue
            } else {
                throw POSIXIOError.ioFailed(operation: "read", errnoCode: errno)
            }
        }
        return totalRead
    }

    static func pwriteAll(fd: Int32, buffer: UnsafeRawPointer, count: Int, offset: Int64) throws {
        var totalWritten = 0
        while totalWritten < count {
            let n = Darwin.pwrite(
                fd,
                buffer.advanced(by: totalWritten),
                count - totalWritten,
                off_t(offset + Int64(totalWritten))
            )
            if n > 0 {
                totalWritten += n
            } else if n < 0 && errno == EINTR {
                continue
            } else {
                throw POSIXIOError.ioFailed(operation: "pwrite", errnoCode: errno)
            }
        }
    }

    static func preadAll(fd: Int32, buffer: UnsafeMutableRawPointer, count: Int, offset: Int64) throws -> Int {
        var totalRead = 0
        while totalRead < count {
            let n = Darwin.pread(
                fd,
                buffer.advanced(by: totalRead),
                count - totalRead,
                off_t(offset + Int64(totalRead))
            )
            if n > 0 {
                totalRead += n
            } else if n == 0 {
                break
            } else if errno == EINTR {
                continue
            } else {
                throw POSIXIOError.ioFailed(operation: "pread", errnoCode: errno)
            }
        }
        return totalRead
    }

    static func preallocateOrWriteFile(
        path: String,
        byteCount: Int64,
        chunkSize: Int = 1024 * 1024,
        noCache: Bool = true,
        syncOnFinish: SyncPolicy = .fsyncEnd,
        seed: UInt64 = 0xCAFE_BABE_1234_5678
    ) throws {
        let fd = try openFile(
            path: path,
            flags: O_CREAT | O_WRONLY | O_TRUNC,
            noCache: noCache,
            disableReadAhead: true
        )
        defer { closeFile(fd) }

        let safeChunk = max(4096, chunkSize)
        let buffer = AlignedBuffer(byteCount: safeChunk)
        buffer.fillHighEntropy(seed: seed)

        var remaining = byteCount
        var counter: UInt64 = 1
        while remaining > 0 {
            try Task.checkCancellation()
            let toWrite = Int(min(Int64(safeChunk), remaining))
            buffer.stampPageSalts(baseCounter: counter)
            try writeAll(fd: fd, buffer: buffer.rawPointer, count: toWrite)
            remaining -= Int64(toWrite)
            counter &+= 1
        }
        try syncFile(fd: fd, policy: syncOnFinish)
    }

    private static func queryStatFS(at url: URL) -> Darwin.statfs? {
        let fd = Darwin.open(url.path, O_RDONLY)
        guard fd >= 0 else { return nil }
        defer { Darwin.close(fd) }
        var info = Darwin.statfs()
        guard Darwin.fstatfs(fd, &info) == 0 else { return nil }
        return info
    }

    static func fileSystemType(at url: URL) -> String {
        if var stat = queryStatFS(at: url) {
            let rawName = withUnsafePointer(to: &stat.f_fstypename) { ptr -> String in
                let capacity = MemoryLayout.size(ofValue: stat.f_fstypename)
                return ptr.withMemoryRebound(to: CChar.self, capacity: capacity) { cstr in
                    String(cString: cstr)
                }
            }
            let lower = rawName.lowercased()
            switch lower {
            case "apfs": return "APFS"
            case "exfat": return "exFAT"
            case "msdos": return "FAT32 / MS-DOS"
            case "ntfs": return "NTFS"
            case "hfs": return "HFS+"
            default:
                if !rawName.isEmpty { return rawName.uppercased() }
            }
        }
        if let vals = try? url.resourceValues(forKeys: [.volumeLocalizedFormatDescriptionKey]),
           let desc = vals.volumeLocalizedFormatDescription,
           !desc.isEmpty {
            return desc
        }
        return "未知"
    }

    static func capacityInfo(at url: URL) -> (totalBytes: Int64, availableBytes: Int64) {
        let keys: Set<URLResourceKey> = [
            .volumeTotalCapacityKey,
            .volumeAvailableCapacityKey,
            .volumeAvailableCapacityForImportantUsageKey,
            .volumeIsInternalKey
        ]
        if let values = try? url.resourceValues(forKeys: keys) {
            let total = values.volumeTotalCapacity.map { Int64($0) } ?? 0
            let isInternal = values.volumeIsInternal ?? true
            let important = values.volumeAvailableCapacityForImportantUsage ?? 0
            let standard = values.volumeAvailableCapacity.map { Int64($0) } ?? 0
            let chosenAvailable: Int64
            if isInternal && important > 0 {
                chosenAvailable = important
            } else if standard > 0 {
                chosenAvailable = standard
            } else {
                chosenAvailable = important
            }
            if total > 0 && chosenAvailable >= 0 {
                return (total, chosenAvailable)
            }
        }

        if let stat = queryStatFS(at: url) {
            let bsize = Int64(stat.f_bsize)
            let total = Int64(stat.f_blocks) * bsize
            let avail = Int64(stat.f_bavail) * bsize
            return (max(total, 0), max(avail, 0))
        }

        if let attrs = try? FileManager.default.attributesOfFileSystem(forPath: url.path) {
            let total = (attrs[.systemSize] as? NSNumber)?.int64Value ?? 0
            let avail = (attrs[.systemFreeSize] as? NSNumber)?.int64Value ?? 0
            return (max(total, 0), max(avail, 0))
        }

        return (0, 0)
    }

    static func probeWritable(at directory: URL) -> Bool {
        let testURL = directory.appendingPathComponent(".fg_write_probe_\(UUID().uuidString)")
        let fd = Darwin.open(testURL.path, O_CREAT | O_WRONLY | O_TRUNC, mode_t(S_IRUSR | S_IWUSR))
        if fd >= 0 {
            Darwin.close(fd)
            try? FileManager.default.removeItem(at: testURL)
            return true
        }
        return false
    }

    static func workingDirectory(for rootURL: URL) throws -> URL {
        let tempDir = rootURL.appendingPathComponent(tempDirectoryName, isDirectory: true)
        let fm = FileManager.default
        if !fm.fileExists(atPath: tempDir.path) {
            try fm.createDirectory(at: tempDir, withIntermediateDirectories: true)
        }
        var mutableDir = tempDir
        var resourceValues = URLResourceValues()
        resourceValues.isExcludedFromBackup = true
        try? mutableDir.setResourceValues(resourceValues)
        return tempDir
    }

    static func cleanupTempArtifacts(under rootURL: URL) {
        let fm = FileManager.default
        let tempDir = rootURL.appendingPathComponent(tempDirectoryName, isDirectory: true)
        guard fm.fileExists(atPath: tempDir.path) else { return }
        if let contents = try? fm.contentsOfDirectory(at: tempDir, includingPropertiesForKeys: nil) {
            for item in contents {
                try? fm.removeItem(at: item)
            }
        }
        try? fm.removeItem(at: tempDir)
    }
}
