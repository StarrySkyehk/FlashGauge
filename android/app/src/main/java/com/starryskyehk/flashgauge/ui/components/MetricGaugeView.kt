package com.starryskyehk.flashgauge.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.starryskyehk.flashgauge.model.Random4KMetric
import com.starryskyehk.flashgauge.model.StatisticsSummary
import com.starryskyehk.flashgauge.ui.theme.FGCard
import com.starryskyehk.flashgauge.ui.theme.FGColors
import com.starryskyehk.flashgauge.ui.theme.FGFormat
import com.starryskyehk.flashgauge.ui.theme.StatusPill

@Composable
fun MetricGaugeView(
    value: Double,
    maxReference: Double,
    unit: String,
    label: String,
    tint: Color
) {
    val norm = if (maxReference > 0) (value / maxReference).toFloat().coerceIn(0f, 1f) else 0f
    Box(
        modifier = Modifier.size(185.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(185.dp)) {
            val stroke = Stroke(width = 14.dp.toPx(), cap = StrokeCap.Round)
            drawArc(
                color = FGColors.Border,
                startAngle = 140f,
                sweepAngle = 260f,
                useCenter = false,
                style = stroke
            )
            drawArc(
                brush = Brush.sweepGradient(listOf(tint.copy(alpha = 0.55f), tint)),
                startAngle = 140f,
                sweepAngle = 260f * norm,
                useCenter = false,
                style = stroke
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, color = FGColors.TextSecondary, fontSize = 11.sp)
            Text(
                text = if (value >= 1000) String.format("%.0f", value) else String.format("%.1f", value),
                color = FGColors.TextPrimary,
                fontSize = 32.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
            Text(unit, color = tint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
fun StatSummaryTile(
    title: String,
    summary: StatisticsSummary,
    tint: Color
) {
    FGCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(title, color = FGColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            StatusPill(
                text = "${summary.stability.label} · CV ${String.format("%.1f%%", summary.cvPercent)}",
                color = FGColors.stabilityColor(summary.stability)
            )
        }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = FGFormat.mbpsNumber(summary.median),
                color = tint,
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
            Text("MB/s (中位数)", color = FGColors.TextSecondary, fontSize = 12.sp)
        }
        Spacer(Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            MiniStat("最小", FGFormat.mbpsNumber(summary.min))
            MiniStat("最大", FGFormat.mbpsNumber(summary.max))
            MiniStat("均值", FGFormat.mbpsNumber(summary.mean))
            MiniStat("轮次", "${summary.samples.size}")
        }
    }
}

@Composable
private fun MiniStat(label: String, value: String) {
    Column {
        Text(label, color = FGColors.TextMuted, fontSize = 10.sp)
        Text(value, color = FGColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace)
    }
}

@Composable
fun Random4KTile(
    title: String,
    metric: Random4KMetric,
    tint: Color
) {
    FGCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(title, color = FGColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            StatusPill(
                text = "Q${metric.queueDepth} · ${metric.iops.stability.label}",
                color = FGColors.stabilityColor(metric.iops.stability)
            )
        }
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = FGFormat.iopsFull(metric.iops.median),
                    color = tint,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = String.format("%.2f MB/s", metric.mbps.median),
                    color = FGColors.TextPrimary,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("中位延迟 ${FGFormat.latencyUs(metric.latency.p50Us)}", color = FGColors.TextSecondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                Text("P99 ${FGFormat.latencyUs(metric.latency.p99Us)}", color = FGColors.Amber, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Min ${FGFormat.iopsShort(metric.iops.min)}", color = FGColors.TextMuted, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            Text("Max ${FGFormat.iopsShort(metric.iops.max)}", color = FGColors.TextMuted, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            Text(String.format("CV %.1f%%", metric.iops.cvPercent), color = FGColors.TextMuted, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
        }
    }
}
