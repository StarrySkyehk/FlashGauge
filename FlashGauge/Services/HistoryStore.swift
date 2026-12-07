import Foundation

struct DriveProfile: Identifiable, Sendable {
    let id: String
    let displayName: String
    let isExternal: Bool
    let fileSystemType: String
    let runCount: Int
    let latestTimestamp: Date
    let bestSeqReadMBps: Double?
    let bestSeqWriteMBps: Double?
    let best4KReadIOPS: Double?
    let best4KWriteIOPS: Double?
    let latestPostCacheMBps: Double?
    let latestNANDType: InferredNANDType?
    let records: [HistoryRecord]
}

@MainActor
final class HistoryStore: ObservableObject {
    @Published private(set) var records: [HistoryRecord] = []

    private let storeFileURL: URL

    init(storeFileURL: URL? = nil) {
        if let customURL = storeFileURL {
            self.storeFileURL = customURL
        } else {
            let appSupport = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first!
            let dir = appSupport.appendingPathComponent("FlashGauge", isDirectory: true)
            try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
            self.storeFileURL = dir.appendingPathComponent("history_v1.json")
        }
        load()
    }

    func load() {
        guard FileManager.default.fileExists(atPath: storeFileURL.path),
              let data = try? Data(contentsOf: storeFileURL) else {
            records = []
            return
        }
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .iso8601
        if let decoded = try? decoder.decode([HistoryRecord].self, from: data) {
            records = decoded.sorted(by: { $0.timestamp > $1.timestamp })
        }
    }

    func saveRecord(_ record: HistoryRecord) {
        records.insert(record, at: 0)
        persist()
    }

    func deleteRecord(id: UUID) {
        records.removeAll(where: { $0.id == id })
        persist()
    }

    func clearAll() {
        records.removeAll()
        persist()
    }

    private func persist() {
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
        encoder.dateEncodingStrategy = .iso8601
        if let data = try? encoder.encode(records) {
            try? data.write(to: storeFileURL, options: .atomic)
        }
    }

    var driveProfiles: [DriveProfile] {
        let grouped = Dictionary(grouping: records, by: \.targetId)
        return grouped.map { targetId, groupRecords in
            let sorted = groupRecords.sorted(by: { $0.timestamp > $1.timestamp })
            let latest = sorted[0]

            var bestSeqR: Double?
            var bestSeqW: Double?
            var best4KR: Double?
            var best4KW: Double?
            var latestPostCache: Double?
            var latestNAND: InferredNANDType?

            for rec in sorted {
                switch rec.payload {
                case let .benchmark(b):
                    if let sr = b.seqRead?.median {
                        bestSeqR = max(bestSeqR ?? 0, sr)
                    }
                    if let sw = b.seqWrite?.median {
                        bestSeqW = max(bestSeqW ?? 0, sw)
                    }
                    if let r4k = b.random4KReadHighQD?.iops.median ?? b.random4KReadQ1?.iops.median {
                        best4KR = max(best4KR ?? 0, r4k)
                    }
                    if let w4k = b.random4KWriteHighQD?.iops.median ?? b.random4KWriteQ1?.iops.median {
                        best4KW = max(best4KW ?? 0, w4k)
                    }
                case let .stress(s):
                    if latestPostCache == nil {
                        latestPostCache = s.slcAnalysis.postCacheSpeedMBps
                    }
                    if latestNAND == nil {
                        latestNAND = s.nandReport.inferredType
                    }
                    bestSeqW = max(bestSeqW ?? 0, s.peakMBps)
                case let .diagnostics(d):
                    bestSeqR = max(bestSeqR ?? 0, d.peakSeqReadMBps)
                    bestSeqW = max(bestSeqW ?? 0, d.peakSeqWriteMBps)
                default:
                    break
                }
            }

            return DriveProfile(
                id: targetId,
                displayName: latest.targetName,
                isExternal: latest.isExternal,
                fileSystemType: latest.fileSystemType,
                runCount: sorted.count,
                latestTimestamp: latest.timestamp,
                bestSeqReadMBps: bestSeqR,
                bestSeqWriteMBps: bestSeqW,
                best4KReadIOPS: best4KR,
                best4KWriteIOPS: best4KW,
                latestPostCacheMBps: latestPostCache,
                latestNANDType: latestNAND,
                records: sorted
            )
        }
        .sorted(by: { $0.latestTimestamp > $1.latestTimestamp })
    }

    func latestBenchmark(for targetId: String) -> BenchmarkRunResult? {
        for rec in records where rec.targetId == targetId {
            if case let .benchmark(b) = rec.payload {
                return b
            }
        }
        return nil
    }

    func latestNANDReport(for targetId: String) -> (StressTestResult, Date)? {
        for rec in records where rec.targetId == targetId {
            if case let .stress(s) = rec.payload {
                return (s, rec.timestamp)
            }
        }
        return nil
    }

    /// Compares the latest benchmark on a drive against the earliest recorded benchmark on that same drive.
    func degradationAlert(for targetId: String) -> String? {
        let benchRecords = records
            .filter { $0.targetId == targetId }
            .compactMap { rec -> (Date, Double, BenchmarkRunResult)? in
                if case let .benchmark(b) = rec.payload {
                    return (rec.timestamp, rec.deviceSnapshot.occupancyPercent, b)
                }
                return nil
            }
            .sorted(by: { $0.0 < $1.0 })

        guard benchRecords.count >= 2,
              let earliest = benchRecords.first,
              let latest = benchRecords.last,
              let w0 = earliest.2.seqWrite?.median,
              let w1 = latest.2.seqWrite?.median,
              w0 > 0 else {
            return nil
        }

        let deltaPct = (w1 - w0) / w0 * 100.0
        if deltaPct <= -20.0 {
            return String(
                format: "历史对比提醒：当前顺序写入相比首次建档下降 %.1f%%（当时占用 %.0f%% → 当前 %.0f%%）。",
                abs(deltaPct),
                earliest.1,
                latest.1
            )
        }
        return nil
    }
}
