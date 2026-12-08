package com.starryskyehk.flashgauge.service

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import androidx.core.content.FileProvider
import com.starryskyehk.flashgauge.model.HistoryRecord
import com.starryskyehk.flashgauge.model.RecordPayload
import com.starryskyehk.flashgauge.model.StatisticsSummary
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object ReportExporter {
    private val json = Json { prettyPrint = true; encodeDefaults = true }

    fun formatDateFull(epochMs: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(epochMs))

    fun formatLatencyUs(us: Double): String =
        if (us >= 1000.0) String.format("%.2f ms", us / 1000.0) else String.format("%.0f µs", us)

    fun exportJsonFile(context: Context, record: HistoryRecord): File {
        val dir = File(context.cacheDir, "reports").apply { mkdirs() }
        val file = File(dir, "FlashGauge_${sanitized(record.targetName)}_${token(record.timestampEpochMs)}.json")
        file.writeText(json.encodeToString(record))
        return file
    }

    fun exportCsvFile(context: Context, record: HistoryRecord): File {
        val dir = File(context.cacheDir, "reports").apply { mkdirs() }
        val file = File(dir, "FlashGauge_${sanitized(record.targetName)}_${token(record.timestampEpochMs)}.csv")
        file.writeText(buildCsvString(record))
        return file
    }

    fun buildCsvString(record: HistoryRecord): String {
        val lines = mutableListOf<String>()
        lines += "# FlashGauge Export,${record.targetName},${record.fileSystemType},${formatDateFull(record.timestampEpochMs)}"

        when (val p = record.payload) {
            is RecordPayload.Benchmark -> {
                val b = p.result
                lines += "Metric,QueueDepth,Median,Min,Max,Mean,CV_Percent,Stability"
                b.seqRead?.let { lines += statRow("Sequential_Read_MBps", 1, it) }
                b.seqWrite?.let { lines += statRow("Sequential_Write_MBps", 1, it) }
                b.mixed?.let { lines += statRow("Mixed_IO_MBps", 1, it) }
                b.random4KReadQ1?.let {
                    lines += statRow("Random_4K_Read_IOPS", it.queueDepth, it.iops)
                    lines += statRow("Random_4K_Read_MBps", it.queueDepth, it.mbps)
                }
                b.random4KWriteQ1?.let {
                    lines += statRow("Random_4K_Write_IOPS", it.queueDepth, it.iops)
                    lines += statRow("Random_4K_Write_MBps", it.queueDepth, it.mbps)
                }
                b.random4KReadHighQD?.let { lines += statRow("Random_4K_Read_IOPS", it.queueDepth, it.iops) }
                b.random4KWriteHighQD?.let { lines += statRow("Random_4K_Write_IOPS", it.queueDepth, it.iops) }
            }
            is RecordPayload.Stress -> {
                lines += "Elapsed_Sec,Written_GB,Instant_MBps,RollingAvg_MBps,ThermalLevel,Latency_ms"
                p.result.samples.forEach { s ->
                    lines += String.format(
                        Locale.US,
                        "%.3f,%.4f,%.2f,%.2f,%d,%.2f",
                        s.elapsedSeconds,
                        s.writtenGB,
                        s.instantMBps,
                        s.rollingAvgMBps,
                        s.thermalLevel,
                        s.latencyMs
                    )
                }
            }
            is RecordPayload.Occupancy -> {
                lines += "TargetOcc_Pct,ActualOcc_Pct,SeqWrite_MBps,SeqRead_MBps,Rand4KWrite_IOPS,Rand4KRead_IOPS"
                p.result.points.forEach { pt ->
                    lines += String.format(
                        Locale.US,
                        "%.1f,%.2f,%.2f,%.2f,%.1f,%.1f",
                        pt.targetOccupancyPercent,
                        pt.actualOccupancyPercent,
                        pt.seqWriteMBps,
                        pt.seqReadMBps,
                        pt.rand4KWriteIOPS,
                        pt.rand4KReadIOPS
                    )
                }
            }
            is RecordPayload.Diagnostics -> {
                lines += "Burst_Index,Elapsed_Sec,Speed_MBps,Latency_ms"
                p.result.burstSamples.forEachIndexed { idx, s ->
                    lines += String.format(Locale.US, "%d,%.3f,%.2f,%.2f", idx + 1, s.elapsedSeconds, s.instantMBps, s.latencyMs)
                }
            }
            is RecordPayload.Scenarios -> {
                lines += "Scenario,PrimaryMetricLabel,PrimaryMetricValue,Score,Passed,Duration_Sec"
                p.result.items.forEach { item ->
                    lines += "\"${item.title}\",\"${item.primaryMetricLabel}\",\"${item.primaryMetricValue}\",${item.score},${item.passed},${String.format(Locale.US, "%.2f", item.durationSeconds)}"
                }
            }
        }
        return lines.joinToString("\n")
    }

    fun exportMarkdown(record: HistoryRecord): String {
        val sb = StringBuilder()
        sb.appendLine("### FlashGauge Android 存储测速报告")
        sb.appendLine("- **时间**: ${formatDateFull(record.timestampEpochMs)}")
        sb.appendLine("- **设备**: ${record.deviceSnapshot.modelName} (Android ${record.deviceSnapshot.androidVersion})")
        sb.appendLine(
            String.format(
                Locale.US,
                "- **目标卷**: %s (%s, 已用 %.1f%%)",
                record.targetName,
                record.fileSystemType,
                record.deviceSnapshot.occupancyPercent
            )
        )
        sb.appendLine("- **测试类型**: ${record.payload.categoryTitle}")

        when (val p = record.payload) {
            is RecordPayload.Benchmark -> {
                val b = p.result
                b.seqRead?.let {
                    sb.appendLine(String.format(Locale.US, "- **顺序读取**: 中位数 %.1f MB/s (最小 %.1f / 最大 %.1f, CV %.1f%% %s)", it.median, it.min, it.max, it.cvPercent, it.stability.label))
                }
                b.seqWrite?.let {
                    sb.appendLine(String.format(Locale.US, "- **顺序写入**: 中位数 %.1f MB/s (最小 %.1f / 最大 %.1f, CV %.1f%% %s)", it.median, it.min, it.max, it.cvPercent, it.stability.label))
                }
                (b.random4KReadHighQD ?: b.random4KReadQ1)?.let {
                    sb.appendLine(String.format(Locale.US, "- **随机 4K 读取 (Q%d)**: %.0f IOPS (%.2f MB/s, P99 %s)", it.queueDepth, it.iops.median, it.mbps.median, formatLatencyUs(it.latency.p99Us)))
                }
                (b.random4KWriteHighQD ?: b.random4KWriteQ1)?.let {
                    sb.appendLine(String.format(Locale.US, "- **随机 4K 写入 (Q%d)**: %.0f IOPS (%.2f MB/s, P99 %s)", it.queueDepth, it.iops.median, it.mbps.median, formatLatencyUs(it.latency.p99Us)))
                }
                sb.appendLine("- **稳定性诊断**: ${b.stabilityDiagnosis}")
            }
            is RecordPayload.Stress -> {
                val s = p.result
                sb.appendLine(String.format(Locale.US, "- **累计写入**: %.2f GB | 峰值 %.0f MB/s | 均速 %.0f MB/s", s.totalWrittenGB, s.peakMBps, s.averageMBps))
                sb.appendLine("- **SLC 分析**: ${s.slcAnalysis.summary}")
                sb.appendLine("- **颗粒推断**: ${s.nandReport.inferredType.displayName} (置信度 ${s.nandReport.confidencePercent}%)")
            }
            is RecordPayload.Occupancy -> {
                sb.appendLine("- **满盘衰减总结**: ${p.result.summary}")
                sb.appendLine("- **建议**: ${p.result.recommendation}")
            }
            is RecordPayload.Diagnostics -> {
                val d = p.result
                sb.appendLine("- **链路等级**: ${d.estimatedTier.displayName} | 健康分 ${d.healthScore}/100")
                sb.appendLine(String.format(Locale.US, "- **峰值读/写**: %.0f / %.0f MB/s | P99 延迟 %.1f ms | 微卡顿 %d 次", d.peakSeqReadMBps, d.peakSeqWriteMBps, d.burstLatencyP99Ms, d.stutterCount))
                sb.appendLine("- **结论**: ${d.verdict}")
            }
            is RecordPayload.Scenarios -> {
                val sc = p.result
                sb.appendLine("- **综合评分**: ${sc.overallScore}/100 — ${sc.overallVerdict}")
                sc.items.forEach { item ->
                    sb.appendLine("  - ${item.title}: **${item.primaryMetricValue}** (${if (item.passed) "通过" else "不达标"}, 评分 ${item.score})")
                }
            }
        }
        return sb.toString()
    }

    fun renderPngReportFile(context: Context, record: HistoryRecord): File {
        val width = 1080
        val height = 1320
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#090E17") }
        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#131B2B") }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#25334E")
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F4F7FC")
            textSize = 46f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#94A3B8")
            textSize = 28f
        }
        val cyanPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#00D4FF")
            textSize = 44f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val emeraldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#00E5A0")
            textSize = 44f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val amberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FFB020")
            textSize = 30f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E2E8F0")
            textSize = 27f
        }

        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        // Header
        canvas.drawText("⚡ FlashGauge 存储测速战报", 56f, 96f, titlePaint)
        canvas.drawText("${formatDateFull(record.timestampEpochMs)} · ${record.payload.categoryTitle}", 56f, 142f, subPaint)

        // Device card
        val devRect = RectF(48f, 176f, width - 48f, 330f)
        canvas.drawRoundRect(devRect, 24f, 24f, cardPaint)
        canvas.drawRoundRect(devRect, 24f, 24f, borderPaint)
        canvas.drawText("设备：${record.deviceSnapshot.modelName} (Android ${record.deviceSnapshot.androidVersion})", 76f, 232f, bodyPaint)
        canvas.drawText(
            String.format(
                Locale.US,
                "卷：%s (%s) · 空间占用 %.1f%%",
                record.targetName,
                record.fileSystemType,
                record.deviceSnapshot.occupancyPercent
            ),
            76f,
            286f,
            subPaint
        )

        var y = 370f
        fun drawMetricCard(label: String, value: String, sub: String, valPaint: Paint) {
            val r = RectF(48f, y, width - 48f, y + 175f)
            canvas.drawRoundRect(r, 24f, 24f, cardPaint)
            canvas.drawRoundRect(r, 24f, 24f, borderPaint)
            canvas.drawText(label, 76f, y + 48f, subPaint)
            canvas.drawText(value, 76f, y + 108f, valPaint)
            canvas.drawText(sub, 76f, y + 148f, subPaint)
            y += 198f
        }

        when (val p = record.payload) {
            is RecordPayload.Benchmark -> {
                val b = p.result
                b.seqRead?.let {
                    drawMetricCard("顺序读取中位数", String.format("%.1f MB/s", it.median), "极差 ${it.min.toInt()}–${it.max.toInt()} MB/s · CV ${String.format("%.1f%%", it.cvPercent)} (${it.stability.label})", cyanPaint)
                }
                b.seqWrite?.let {
                    drawMetricCard("顺序写入中位数", String.format("%.1f MB/s", it.median), "极差 ${it.min.toInt()}–${it.max.toInt()} MB/s · CV ${String.format("%.1f%%", it.cvPercent)} (${it.stability.label})", emeraldPaint)
                }
                (b.random4KReadHighQD ?: b.random4KReadQ1)?.let {
                    drawMetricCard("随机 4K 读取 (Q${it.queueDepth})", String.format("%,.0f IOPS", it.iops.median), String.format("%.2f MB/s · P99 延迟 %s", it.mbps.median, formatLatencyUs(it.latency.p99Us)), cyanPaint)
                }
                (b.random4KWriteHighQD ?: b.random4KWriteQ1)?.let {
                    drawMetricCard("随机 4K 写入 (Q${it.queueDepth})", String.format("%,.0f IOPS", it.iops.median), String.format("%.2f MB/s · P99 延迟 %s", it.mbps.median, formatLatencyUs(it.latency.p99Us)), emeraldPaint)
                }
            }
            is RecordPayload.Stress -> {
                val s = p.result
                drawMetricCard("缓内高速峰值", String.format("%.0f MB/s", s.slcAnalysis.slcSpeedMBps), if (s.slcAnalysis.exhaustionDetected) String.format("SLC 缓存耗尽点：%.2f GB", s.slcAnalysis.exhaustionPointGB ?: 0.0) else "未触及缓存耗尽拐点", cyanPaint)
                drawMetricCard("缓外真实直写", String.format("%.0f MB/s", s.slcAnalysis.postCacheSpeedMBps), String.format("跌落 %.1f%% · 共写入 %.2f GB", s.slcAnalysis.dropPercent, s.totalWrittenGB), emeraldPaint)
                drawMetricCard("颗粒意识推断", s.nandReport.inferredType.displayName, "置信度 ${s.nandReport.confidencePercent}% · 建议保留 ≥${s.nandReport.recommendedFreeSpacePercent}% 空间", amberPaint)
            }
            is RecordPayload.Occupancy -> {
                val o = p.result
                drawMetricCard("满盘衰减拐点", o.degradationKneePercent?.let { String.format("%.1f%% 占用", it) } ?: "未现明显拐点", String.format("顺序写降幅 %.1f%% · 4K 写降幅 %.1f%%", o.seqWriteDropPercent, o.rand4KWriteDropPercent), amberPaint)
                drawMetricCard("工程建议", o.recommendation.take(36), o.summary.take(44), bodyPaint)
            }
            is RecordPayload.Diagnostics -> {
                val d = p.result
                drawMetricCard("协商总线等级", d.estimatedTier.displayName, "连接健康评分：${d.healthScore} / 100", emeraldPaint)
                drawMetricCard("链路峰值读/写", String.format("%.0f / %.0f MB/s", d.peakSeqReadMBps, d.peakSeqWriteMBps), String.format("突发微卡顿 %d 次 · P99 延迟 %.1f ms", d.stutterCount, d.burstLatencyP99Ms), cyanPaint)
                drawMetricCard("诊断结论", d.verdict.take(34), d.recommendations.firstOrNull()?.take(42) ?: "", bodyPaint)
            }
            is RecordPayload.Scenarios -> {
                val sc = p.result
                drawMetricCard("真实场景综合评分", "${sc.overallScore} / 100", sc.overallVerdict.take(42), emeraldPaint)
                sc.items.take(3).forEach { item ->
                    drawMetricCard(item.title, item.primaryMetricValue, "${item.score} 分 · ${if (item.passed) "达标" else "受限"}", cyanPaint)
                }
            }
        }

        canvas.drawText("Generated by FlashGauge for Android · Direct FileDescriptor I/O", 56f, height - 56f, subPaint)

        val dir = File(context.cacheDir, "reports").apply { mkdirs() }
        val outFile = File(dir, "FlashGauge_${sanitized(record.targetName)}_${token(record.timestampEpochMs)}.png")
        FileOutputStream(outFile).use { fos ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
        }
        bmp.recycle()
        return outFile
    }

    fun uriForFile(context: Context, file: File): Uri {
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }

    private fun statRow(name: String, qd: Int, s: StatisticsSummary): String =
        String.format(Locale.US, "%s,%d,%.2f,%.2f,%.2f,%.2f,%.2f,%s", name, qd, s.median, s.min, s.max, s.mean, s.cvPercent, s.stability.label)

    private fun sanitized(name: String): String =
        name.map { if (it.isLetterOrDigit() || it == '-' || it == '_') it else '_' }.joinToString("").take(24)

    private fun token(epochMs: Long): String =
        SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(epochMs))
}
