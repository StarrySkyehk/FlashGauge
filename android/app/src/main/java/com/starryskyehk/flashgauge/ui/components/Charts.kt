package com.starryskyehk.flashgauge.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.starryskyehk.flashgauge.model.OccupancyPoint
import com.starryskyehk.flashgauge.model.SLCCacheAnalysis
import com.starryskyehk.flashgauge.model.SpeedSample
import com.starryskyehk.flashgauge.model.StatisticsSummary
import com.starryskyehk.flashgauge.ui.theme.FGCard
import com.starryskyehk.flashgauge.ui.theme.FGColors
import com.starryskyehk.flashgauge.ui.theme.FGFormat
import kotlin.math.max

@Composable
fun LiveSpeedChart(samples: List<SpeedSample>, tint: Color, height: Dp = 140.dp) {
    if (samples.isEmpty()) {
        Box(modifier = Modifier.fillMaxWidth().height(height), contentAlignment = Alignment.Center) {
            Text("等待采样数据...", color = FGColors.TextMuted, fontSize = 12.sp)
        }
        return
    }

    val maxSpeed = max(50.0, (samples.maxOfOrNull { it.instantMBps } ?: 100.0) * 1.15)
    Canvas(modifier = Modifier.fillMaxWidth().height(height)) {
        val w = size.width
        val h = size.height
        val dash = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)
        for (i in 1..3) {
            val y = h * i / 4f
            drawLine(FGColors.Border.copy(alpha = 0.7f), Offset(0f, y), Offset(w, y), strokeWidth = 1f, pathEffect = dash)
        }
        if (samples.size < 2) return@Canvas
        val linePath = Path()
        val fillPath = Path()
        samples.forEachIndexed { idx, s ->
            val x = idx.toFloat() / (samples.size - 1).toFloat() * w
            val y = h - (s.instantMBps / maxSpeed).toFloat().coerceIn(0f, 1f) * h
            if (idx == 0) {
                linePath.moveTo(x, y)
                fillPath.moveTo(x, h)
                fillPath.lineTo(x, y)
            } else {
                linePath.lineTo(x, y)
                fillPath.lineTo(x, y)
            }
        }
        fillPath.lineTo(w, h)
        fillPath.close()
        drawPath(fillPath, Brush.verticalGradient(listOf(tint.copy(alpha = 0.32f), tint.copy(alpha = 0.02f))))
        drawPath(linePath, tint, style = Stroke(width = 3f, cap = StrokeCap.Round))
    }
}

@Composable
fun SLCCurveChart(samples: List<SpeedSample>, analysis: SLCCacheAnalysis?, height: Dp = 200.dp) {
    if (samples.isEmpty()) {
        Box(modifier = Modifier.fillMaxWidth().height(height), contentAlignment = Alignment.Center) {
            Text("暂无写入曲线数据", color = FGColors.TextMuted, fontSize = 12.sp)
        }
        return
    }

    val maxY = max(50.0, (samples.maxOfOrNull { it.instantMBps } ?: 100.0) * 1.15)
    val maxX = max(0.05, samples.last().writtenGB)

    Column {
        Canvas(modifier = Modifier.fillMaxWidth().height(height)) {
            val w = size.width
            val h = size.height

            if (analysis != null && analysis.exhaustionDetected && analysis.exhaustionPointGB != null) {
                val splitX = (analysis.exhaustionPointGB / maxX).toFloat().coerceIn(0f, 1f) * w
                drawRect(FGColors.WriteEmerald.copy(alpha = 0.09f), Offset.Zero, Size(splitX, h))
                drawRect(FGColors.Amber.copy(alpha = 0.09f), Offset(splitX, 0f), Size(w - splitX, h))
                drawLine(
                    color = FGColors.Crimson,
                    start = Offset(splitX, 0f),
                    end = Offset(splitX, h),
                    strokeWidth = 3f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)
                )
            }

            val dash = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)
            for (i in 1..3) {
                val y = h * i / 4f
                drawLine(FGColors.Border.copy(alpha = 0.6f), Offset(0f, y), Offset(w, y), strokeWidth = 1f, pathEffect = dash)
            }

            if (samples.size >= 2) {
                val instPath = Path()
                val avgPath = Path()
                samples.forEachIndexed { idx, s ->
                    val x = (s.writtenGB / maxX).toFloat().coerceIn(0f, 1f) * w
                    val yInst = h - (s.instantMBps / maxY).toFloat().coerceIn(0f, 1f) * h
                    val yAvg = h - (s.rollingAvgMBps / maxY).toFloat().coerceIn(0f, 1f) * h
                    if (idx == 0) {
                        instPath.moveTo(x, yInst)
                        avgPath.moveTo(x, yAvg)
                    } else {
                        instPath.lineTo(x, yInst)
                        avgPath.lineTo(x, yAvg)
                    }
                }
                drawPath(instPath, FGColors.ReadCyan, style = Stroke(width = 3.2f, cap = StrokeCap.Round))
                drawPath(avgPath, FGColors.WriteEmerald.copy(alpha = 0.8f), style = Stroke(width = 2.2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 6f), 0f)))
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("0 GB", color = FGColors.TextMuted, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
            Text("蓝线=瞬时 · 绿虚线=均速", color = FGColors.TextSecondary, fontSize = 10.sp)
            Text(String.format("%.1f GB", maxX), color = FGColors.TextMuted, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
        }
    }
}

@Composable
fun RoundComparisonChart(label: String, summary: StatisticsSummary, tint: Color) {
    FGCard {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("$label 分轮分布", color = FGColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Text("虚线 = 中位数 ${FGFormat.mbpsNumber(summary.median)}", color = tint, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
        }
        Spacer(Modifier.height(10.dp))
        val maxVal = max(10.0, summary.max * 1.15)
        Canvas(modifier = Modifier.fillMaxWidth().height(120.dp)) {
            val w = size.width
            val h = size.height
            val n = summary.samples.size.coerceAtLeast(1)
            val slotW = w / n
            val barW = (slotW * 0.52f).coerceAtMost(44f)
            summary.samples.forEachIndexed { idx, v ->
                val barH = (v / maxVal).toFloat().coerceIn(0f, 1f) * h
                val x = idx * slotW + (slotW - barW) / 2f
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(x, h - barH),
                    size = Size(barW, barH),
                    cornerRadius = CornerRadius(8f, 8f)
                )
            }
            val medY = h - (summary.median / maxVal).toFloat().coerceIn(0f, 1f) * h
            drawLine(
                color = FGColors.Amber,
                start = Offset(0f, medY),
                end = Offset(w, medY),
                strokeWidth = 3f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 6f), 0f)
            )
        }
        Spacer(Modifier.height(4.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            summary.samples.forEachIndexed { idx, _ ->
                Text("R${idx + 1}", color = FGColors.TextMuted, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
            }
        }
    }
}

@Composable
fun OccupancyCurveChart(points: List<OccupancyPoint>, height: Dp = 180.dp) {
    if (points.isEmpty()) return
    val maxY = max(50.0, points.maxOf { max(it.seqWriteMBps, it.seqReadMBps) } * 1.15)
    Column {
        Canvas(modifier = Modifier.fillMaxWidth().height(height)) {
            val w = size.width
            val h = size.height
            val dash = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)
            for (i in 1..3) {
                val y = h * i / 4f
                drawLine(FGColors.Border.copy(alpha = 0.6f), Offset(0f, y), Offset(w, y), strokeWidth = 1f, pathEffect = dash)
            }
            if (points.size >= 2) {
                val wPath = Path()
                val rPath = Path()
                points.forEachIndexed { idx, pt ->
                    val x = (pt.actualOccupancyPercent / 100.0).toFloat().coerceIn(0f, 1f) * w
                    val yW = h - (pt.seqWriteMBps / maxY).toFloat().coerceIn(0f, 1f) * h
                    val yR = h - (pt.seqReadMBps / maxY).toFloat().coerceIn(0f, 1f) * h
                    if (idx == 0) {
                        wPath.moveTo(x, yW)
                        rPath.moveTo(x, yR)
                    } else {
                        wPath.lineTo(x, yW)
                        rPath.lineTo(x, yR)
                    }
                    drawCircle(FGColors.WriteEmerald, radius = 7f, center = Offset(x, yW))
                    drawCircle(FGColors.ReadCyan, radius = 6f, center = Offset(x, yR))
                }
                drawPath(wPath, FGColors.WriteEmerald, style = Stroke(width = 4f))
                drawPath(rPath, FGColors.ReadCyan, style = Stroke(width = 3f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)))
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("0% 占用", color = FGColors.TextMuted, fontSize = 10.sp)
            Text("绿=顺序写 · 蓝虚线=顺序读", color = FGColors.TextSecondary, fontSize = 10.sp)
            Text("100% 满盘", color = FGColors.TextMuted, fontSize = 10.sp)
        }
    }
}

@Composable
fun BurstJitterChart(samples: List<SpeedSample>, height: Dp = 140.dp) {
    if (samples.isEmpty()) return
    val maxLat = max(10.0, (samples.maxOfOrNull { it.latencyMs } ?: 20.0) * 1.15)
    Canvas(modifier = Modifier.fillMaxWidth().height(height)) {
        val w = size.width
        val h = size.height
        val step = w / samples.size.coerceAtLeast(1)
        val barW = (step * 0.72f).coerceAtLeast(2f)
        samples.forEachIndexed { idx, s ->
            val bh = (s.latencyMs / maxLat).toFloat().coerceIn(0.02f, 1f) * h
            val col = if (s.latencyMs > 20.0) FGColors.Crimson else FGColors.ReadCyan
            drawRect(col, Offset(idx * step, h - bh), Size(barW, bh))
        }
    }
}
