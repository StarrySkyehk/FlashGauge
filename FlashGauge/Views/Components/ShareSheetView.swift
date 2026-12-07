import SwiftUI
import UIKit

struct ShareSheetView: UIViewControllerRepresentable {
    let activityItems: [Any]

    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: activityItems, applicationActivities: nil)
    }

    func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}

struct SharePayloadItem: Identifiable {
    let id = UUID()
    let items: [Any]
}

struct ExportReportSheet: View {
    let record: HistoryRecord
    @Environment(\.dismiss) private var dismiss
    @State private var sharePayload: SharePayloadItem?
    @State private var copiedNotice = false
    @State private var errorNotice: String?

    var body: some View {
        NavigationStack {
            ZStack {
                FGTheme.canvas.ignoresSafeArea()
                ScrollView {
                    VStack(spacing: 16) {
                        ShareCardView(record: record)
                            .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
                            .overlay(
                                RoundedRectangle(cornerRadius: 18, style: .continuous)
                                    .stroke(FGTheme.border, lineWidth: 1)
                            )

                        VStack(spacing: 10) {
                            exportButton(
                                title: "分享长图报告 (PNG)",
                                subtitle: "生成高清仪表风格长图，支持微信/相册/隔空投送",
                                icon: "photo.fill",
                                color: FGTheme.readCyan
                            ) {
                                if let image = ReportExporter.renderShareImage(for: record) {
                                    sharePayload = SharePayloadItem(items: [image])
                                } else {
                                    errorNotice = "渲染长图失败，请稍后重试。"
                                }
                            }

                            exportButton(
                                title: "导出 JSON 原始数据",
                                subtitle: "包含完整配置、采样点与统计摘要",
                                icon: "curlybraces",
                                color: FGTheme.writeEmerald
                            ) {
                                do {
                                    let url = try ReportExporter.exportJSON(record: record)
                                    sharePayload = SharePayloadItem(items: [url])
                                } catch {
                                    errorNotice = error.localizedDescription
                                }
                            }

                            exportButton(
                                title: "导出 CSV 表格数据",
                                subtitle: "可用 Excel / Numbers 绘制自定义曲线",
                                icon: "tablecells",
                                color: FGTheme.amber
                            ) {
                                do {
                                    let url = try ReportExporter.exportCSV(record: record)
                                    sharePayload = SharePayloadItem(items: [url])
                                } catch {
                                    errorNotice = error.localizedDescription
                                }
                            }

                            exportButton(
                                title: "复制 Markdown 战报",
                                subtitle: "一键复制到剪贴板，适合论坛/社交分享",
                                icon: "doc.on.clipboard",
                                color: FGTheme.violet
                            ) {
                                UIPasteboard.general.string = ReportExporter.exportMarkdown(record: record)
                                copiedNotice = true
                            }
                        }

                        if copiedNotice {
                            Text("已将 Markdown 报告复制到剪贴板")
                                .font(.caption.weight(.medium))
                                .foregroundColor(FGTheme.writeEmerald)
                        }
                        if let errorNotice {
                            Text(errorNotice)
                                .font(.caption)
                                .foregroundColor(FGTheme.crimson)
                        }
                    }
                    .padding()
                }
            }
            .navigationTitle("导出与分享报告")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("关闭") { dismiss() }
                }
            }
            .sheet(item: $sharePayload) { payload in
                ShareSheetView(activityItems: payload.items)
            }
        }
        .preferredColorScheme(.dark)
    }

    private func exportButton(
        title: String,
        subtitle: String,
        icon: String,
        color: Color,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            HStack(spacing: 12) {
                Image(systemName: icon)
                    .font(.title3)
                    .foregroundColor(color)
                    .frame(width: 36, height: 36)
                    .background(color.opacity(0.14))
                    .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))

                VStack(alignment: .leading, spacing: 2) {
                    Text(title)
                        .font(.subheadline.weight(.semibold))
                        .foregroundColor(FGTheme.textPrimary)
                    Text(subtitle)
                        .font(.caption)
                        .foregroundColor(FGTheme.textSecondary)
                }
                Spacer()
                Image(systemName: "square.and.arrow.up")
                    .font(.subheadline)
                    .foregroundColor(FGTheme.textSecondary)
            }
            .fgCard()
        }
    }
}
