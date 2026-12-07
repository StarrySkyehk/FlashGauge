import Foundation

private struct SavedBookmarkEntry: Codable {
    let id: String
    let displayName: String
    let bookmarkData: Data
}

@MainActor
final class ExternalStorageManager: ObservableObject {
    @Published private(set) var targets: [StorageTarget] = []
    @Published var selectedTargetID: String = "internal"
    @Published var lastStatusMessage: String?

    private let bookmarksFileURL: URL

    init(bookmarksFileURL: URL? = nil) {
        if let customURL = bookmarksFileURL {
            self.bookmarksFileURL = customURL
        } else {
            let appSupport = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first!
            let dir = appSupport.appendingPathComponent("FlashGauge", isDirectory: true)
            try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
            self.bookmarksFileURL = dir.appendingPathComponent("external_bookmarks_v1.json")
        }
        reloadAllTargets()
    }

    var selectedTarget: StorageTarget {
        targets.first(where: { $0.id == selectedTargetID }) ?? targets[0]
    }

    static func internalRootURL() -> URL {
        FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
    }

    func reloadAllTargets() {
        var nextTargets: [StorageTarget] = [buildInternalTarget()]
        let saved = loadSavedBookmarks()
        var retainedBookmarks: [SavedBookmarkEntry] = []

        for entry in saved {
            var isStale = false
            if let resolved = try? URL(
                resolvingBookmarkData: entry.bookmarkData,
                options: [],
                relativeTo: nil,
                bookmarkDataIsStale: &isStale
            ) {
                let accessed = resolved.startAccessingSecurityScopedResource()
                defer {
                    if accessed { resolved.stopAccessingSecurityScopedResource() }
                }

                if FileManager.default.fileExists(atPath: resolved.path) {
                    let meta = inspectVolume(at: resolved, isInternal: false, fallbackName: entry.displayName)
                    var updatedData = entry.bookmarkData
                    if isStale, let refreshed = try? resolved.bookmarkData(
                        options: [],
                        includingResourceValuesForKeys: nil,
                        relativeTo: nil
                    ) {
                        updatedData = refreshed
                    }
                    let target = StorageTarget(
                        id: entry.id,
                        displayName: entry.displayName,
                        isExternal: true,
                        bookmarkData: updatedData,
                        metadata: meta
                    )
                    nextTargets.append(target)
                    retainedBookmarks.append(SavedBookmarkEntry(
                        id: entry.id,
                        displayName: entry.displayName,
                        bookmarkData: updatedData
                    ))
                }
            }
        }

        if retainedBookmarks.count != saved.count {
            saveBookmarks(retainedBookmarks)
        }
        targets = nextTargets
        if !targets.contains(where: { $0.id == selectedTargetID }) {
            selectedTargetID = "internal"
        }
    }

    func refreshSelectedTargetMetadata() {
        let current = selectedTarget
        if !current.isExternal {
            if let idx = targets.firstIndex(where: { $0.id == "internal" }) {
                targets[idx] = buildInternalTarget()
            }
            return
        }
        guard let bookmark = current.bookmarkData else { return }
        var stale = false
        guard let url = try? URL(
            resolvingBookmarkData: bookmark,
            options: [],
            relativeTo: nil,
            bookmarkDataIsStale: &stale
        ) else {
            reloadAllTargets()
            return
        }
        let accessed = url.startAccessingSecurityScopedResource()
        defer { if accessed { url.stopAccessingSecurityScopedResource() } }
        let meta = inspectVolume(at: url, isInternal: false, fallbackName: current.displayName)
        if let idx = targets.firstIndex(where: { $0.id == current.id }) {
            targets[idx].metadata = meta
        }
    }

    @discardableResult
    func addExternalFolder(_ pickedURL: URL) -> StorageTarget? {
        let accessed = pickedURL.startAccessingSecurityScopedResource()
        defer {
            if accessed { pickedURL.stopAccessingSecurityScopedResource() }
        }

        guard let bookmark = try? pickedURL.bookmarkData(
            options: [],
            includingResourceValuesForKeys: nil,
            relativeTo: nil
        ) else {
            lastStatusMessage = "无法为所选目录创建安全书签权限。"
            return nil
        }

        let meta = inspectVolume(at: pickedURL, isInternal: false, fallbackName: pickedURL.lastPathComponent)
        if meta.isInternal {
            lastStatusMessage = "您选择的是内置存储目录；内置闪存已默认列出，若要测外接 U 盘/SSD 请从“浏览”侧边栏选择对应外置卷。"
        } else {
            lastStatusMessage = "已挂载外接存储：\(meta.name) (\(meta.fileSystemType))"
        }

        let displayName = meta.name.isEmpty ? pickedURL.lastPathComponent : meta.name
        let extID = StorageTarget.makeExternalID(
            name: displayName,
            totalBytes: meta.totalBytes,
            volumeUUID: meta.volumeUUID
        )

        var saved = loadSavedBookmarks().filter { $0.id != extID }
        saved.append(SavedBookmarkEntry(id: extID, displayName: displayName, bookmarkData: bookmark))
        saveBookmarks(saved)

        reloadAllTargets()
        selectedTargetID = extID
        return targets.first(where: { $0.id == extID })
    }

    func removeExternalTarget(id: String) {
        guard id != "internal" else { return }
        let saved = loadSavedBookmarks().filter { $0.id != id }
        saveBookmarks(saved)
        if selectedTargetID == id {
            selectedTargetID = "internal"
        }
        reloadAllTargets()
    }

    func withScopedAccess<T>(to target: StorageTarget, _ work: (URL, VolumeMetadata) async throws -> T) async throws -> T {
        if !target.isExternal {
            let root = Self.internalRootURL()
            let meta = inspectVolume(at: root, isInternal: true, fallbackName: "iPhone 内置存储")
            return try await work(root, meta)
        }

        guard let bookmark = target.bookmarkData else {
            throw POSIXIOError.invalidConfiguration("外接存储权限书签缺失，请重新选择目录。")
        }

        var isStale = false
        let resolvedURL = try URL(
            resolvingBookmarkData: bookmark,
            options: [],
            relativeTo: nil,
            bookmarkDataIsStale: &isStale
        )

        let didAccess = resolvedURL.startAccessingSecurityScopedResource()
        defer {
            if didAccess {
                resolvedURL.stopAccessingSecurityScopedResource()
            }
        }

        guard FileManager.default.fileExists(atPath: resolvedURL.path) else {
            throw POSIXIOError.invalidConfiguration("外接存储已断开或路径不可用，请确认连接后重新选择。")
        }

        let meta = inspectVolume(at: resolvedURL, isInternal: false, fallbackName: target.displayName)
        return try await work(resolvedURL, meta)
    }

    func cleanupAllOrphanedTempFiles() {
        POSIXFileIO.cleanupTempArtifacts(under: Self.internalRootURL())
        for target in targets where target.isExternal {
            guard let bookmark = target.bookmarkData else { continue }
            var stale = false
            if let url = try? URL(resolvingBookmarkData: bookmark, options: [], relativeTo: nil, bookmarkDataIsStale: &stale) {
                let accessed = url.startAccessingSecurityScopedResource()
                defer { if accessed { url.stopAccessingSecurityScopedResource() } }
                POSIXFileIO.cleanupTempArtifacts(under: url)
            }
        }
    }

    private func buildInternalTarget() -> StorageTarget {
        let root = Self.internalRootURL()
        let meta = inspectVolume(at: root, isInternal: true, fallbackName: "内置存储 (APFS)")
        return StorageTarget(
            id: "internal",
            displayName: "内置存储",
            isExternal: false,
            bookmarkData: nil,
            metadata: meta
        )
    }

    private func inspectVolume(at url: URL, isInternal: Bool, fallbackName: String) -> VolumeMetadata {
        let keys: Set<URLResourceKey> = [
            .volumeNameKey,
            .volumeLocalizedNameKey,
            .volumeIsInternalKey,
            .volumeIsRemovableKey,
            .volumeIsReadOnlyKey,
            .volumeMaximumFileSizeKey,
            .volumeUUIDStringKey
        ]
        let vals = try? url.resourceValues(forKeys: keys)
        let cap = POSIXFileIO.capacityInfo(at: url)
        let fsType = POSIXFileIO.fileSystemType(at: url)

        let total = cap.totalBytes
        let avail = cap.availableBytes
        let used = max(0, total - avail)
        let occ = total > 0 ? (Double(used) / Double(total) * 100.0) : 0.0

        let volName = vals?.volumeLocalizedName ?? vals?.volumeName ?? fallbackName
        let reportedInternal = vals?.volumeIsInternal ?? isInternal
        let isRemovable = vals?.volumeIsRemovable ?? !isInternal

        var readOnly = vals?.volumeIsReadOnly ?? false
        if !readOnly && !isInternal {
            if !POSIXFileIO.probeWritable(at: url) {
                readOnly = true
            }
        }

        let maxFileSize = vals?.volumeMaximumFileSize.map { Int64($0) }
        let uuid = vals?.volumeUUIDString

        return VolumeMetadata(
            name: volName,
            fileSystemType: fsType,
            totalBytes: total,
            availableBytes: avail,
            usedBytes: used,
            occupancyPercent: occ,
            isInternal: reportedInternal,
            isRemovable: isRemovable,
            isReadOnly: readOnly,
            maxFileSizeBytes: maxFileSize,
            volumeUUID: uuid
        )
    }

    private func loadSavedBookmarks() -> [SavedBookmarkEntry] {
        guard let data = try? Data(contentsOf: bookmarksFileURL) else { return [] }
        return (try? JSONDecoder().decode([SavedBookmarkEntry].self, from: data)) ?? []
    }

    private func saveBookmarks(_ entries: [SavedBookmarkEntry]) {
        if let data = try? JSONEncoder().encode(entries) {
            try? data.write(to: bookmarksFileURL, options: .atomic)
        }
    }
}
