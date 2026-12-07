import SwiftUI

struct StorageTargetBar: View {
    @ObservedObject var storageManager: ExternalStorageManager
    var isBusy: Bool = false
    @State private var showPicker = false

    private var target: StorageTarget { storageManager.selectedTarget }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 10) {
                Menu {
                    ForEach(storageManager.targets) { item in
                        Button {
                            storageManager.selectedTargetID = item.id
                        } label: {
                            HStack {
                                Label(
                                    item.displayName,
                                    systemImage: item.isExternal ? "externaldrive.fill.connected.to.line.below" : "iphone"
                                )
                                if item.id == storageManager.selectedTargetID {
                                    Image(systemName: "checkmark")
                                }
                            }
                        }
                    }

                    Divider()

                    Button {
                        showPicker = true
                    } label: {
                        Label("挂载外接存储 (USB-C / Lightning)...", systemImage: "plus.circle.fill")
                    }

                    if target.isExternal {
                        Button(role: .destructive) {
                            storageManager.removeExternalTarget(id: target.id)
                        } label: {
                            Label("移除当前外接挂载", systemImage: "eject.fill")
                        }
                    }
                } label: {
                    HStack(spacing: 8) {
                        Image(systemName: target.isExternal ? "externaldrive.fill" : "internaldrive.fill")
                            .foregroundColor(target.isExternal ? FGTheme.writeEmerald : FGTheme.readCyan)
                            .font(.subheadline)
                        VStack(alignment: .leading, spacing: 1) {
                            HStack(spacing: 6) {
                                Text(target.displayName)
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundColor(FGTheme.textPrimary)
                                    .lineLimit(1)
                                StatusPill(
                                    text: target.metadata.fileSystemType,
                                    color: target.metadata.isReadOnly ? FGTheme.crimson : FGTheme.readCyan
                                )
                            }
                            Text(capacitySummary)
                                .font(.caption2.monospacedDigit())
                                .foregroundColor(FGTheme.textSecondary)
                        }
                        Image(systemName: "chevron.up.chevron.down")
                            .font(.caption2)
                            .foregroundColor(FGTheme.textSecondary)
                    }
                }
                .disabled(isBusy)

                Spacer()

                Button {
                    showPicker = true
                } label: {
                    Label("外接盘", systemImage: "cable.connector")
                        .font(.caption.weight(.semibold))
                        .foregroundColor(FGTheme.readCyan)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 6)
                        .background(FGTheme.readCyan.opacity(0.14))
                        .clipShape(Capsule())
                }
                .disabled(isBusy)
            }

            if target.metadata.totalBytes > 0 {
                GeometryReader { geo in
                    let pct = min(max(target.metadata.occupancyPercent / 100.0, 0), 1.0)
                    ZStack(alignment: .leading) {
                        Capsule()
                            .fill(FGTheme.border)
                            .frame(height: 5)
                        Capsule()
                            .fill(pct > 0.85 ? FGTheme.amber : (target.isExternal ? FGTheme.writeEmerald : FGTheme.readCyan))
                            .frame(width: max(6, geo.size.width * pct), height: 5)
                    }
                }
                .frame(height: 5)
            }

            if target.metadata.isReadOnly {
                HStack(spacing: 6) {
                    Image(systemName: "lock.fill")
                        .foregroundColor(FGTheme.amber)
                    Text("只读卷（如 NTFS）：仅支持只读测速与链路检查。")
                        .font(.caption2)
                        .foregroundColor(FGTheme.amber)
                }
            } else if let status = storageManager.lastStatusMessage {
                Text(status)
                    .font(.caption2)
                    .foregroundColor(FGTheme.textSecondary)
                    .lineLimit(2)
            }
        }
        .fgCard(elevated: true)
        .sheet(isPresented: $showPicker) {
            DocumentPickerView { url in
                _ = storageManager.addExternalFolder(url)
            }
        }
    }

    private var capacitySummary: String {
        let m = target.metadata
        if m.totalBytes <= 0 {
            return "容量待刷新"
        }
        return "可用 \(FGFormat.bytes(m.availableBytes)) / 总 \(FGFormat.bytes(m.totalBytes)) (\(String(format: "%.0f%%", m.occupancyPercent)) 已用)"
    }
}
