package com.starryskyehk.flashgauge.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DataObject
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.starryskyehk.flashgauge.model.HistoryRecord
import com.starryskyehk.flashgauge.service.ReportExporter
import com.starryskyehk.flashgauge.ui.theme.FGCard
import com.starryskyehk.flashgauge.ui.theme.FGColors
import com.starryskyehk.flashgauge.ui.theme.FGFormat

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportReportSheet(
    record: HistoryRecord,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var notice by remember { mutableStateOf<String?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = FGColors.Canvas
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("导出与分享报告", color = FGColors.TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text("${record.targetName} · ${FGFormat.dateFull(record.timestampEpochMs)}", color = FGColors.TextSecondary, fontSize = 12.sp)
                }
                TextButton(onClick = onDismiss) {
                    Text("关闭", color = FGColors.ReadCyan)
                }
            }

            ExportOptionRow(
                title = "分享高清长图战报 (PNG)",
                subtitle = "生成 1080×1320 仪表长图，直接分享至微信/相册",
                icon = Icons.Default.Image,
                color = FGColors.ReadCyan
            ) {
                runCatching {
                    val file = ReportExporter.renderPngReportFile(context, record)
                    val uri = ReportExporter.uriForFile(context, file)
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "image/png"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(intent, "分享 FlashGauge 战报"))
                }.onFailure { notice = it.message }
            }

            ExportOptionRow(
                title = "导出 JSON 原始数据",
                subtitle = "包含完整配置、采样点与统计摘要",
                icon = Icons.Default.DataObject,
                color = FGColors.WriteEmerald
            ) {
                runCatching {
                    val file = ReportExporter.exportJsonFile(context, record)
                    val uri = ReportExporter.uriForFile(context, file)
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "application/json"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(intent, "导出 JSON 数据"))
                }.onFailure { notice = it.message }
            }

            ExportOptionRow(
                title = "导出 CSV 表格数据",
                subtitle = "可用 Excel / WPS 绘制自定义曲线",
                icon = Icons.Default.TableChart,
                color = FGColors.Amber
            ) {
                runCatching {
                    val file = ReportExporter.exportCsvFile(context, record)
                    val uri = ReportExporter.uriForFile(context, file)
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/csv"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(intent, "导出 CSV 表格"))
                }.onFailure { notice = it.message }
            }

            ExportOptionRow(
                title = "复制 Markdown 战报",
                subtitle = "一键复制到剪贴板，适合酷安/论坛/社交分享",
                icon = Icons.Default.ContentCopy,
                color = FGColors.Violet
            ) {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("FlashGauge Report", ReportExporter.exportMarkdown(record)))
                notice = "已将 Markdown 报告复制到剪贴板"
            }

            if (notice != null) {
                Text(notice!!, color = FGColors.WriteEmerald, fontSize = 12.sp)
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun ExportOptionRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
    color: Color,
    onClick: () -> Unit
) {
    FGCard(modifier = Modifier.clickable { onClick() }) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(26.dp))
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, color = FGColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text(subtitle, color = FGColors.TextSecondary, fontSize = 11.sp)
            }
            Icon(Icons.Default.Share, contentDescription = null, tint = FGColors.TextSecondary, modifier = Modifier.size(18.dp))
        }
    }
}
