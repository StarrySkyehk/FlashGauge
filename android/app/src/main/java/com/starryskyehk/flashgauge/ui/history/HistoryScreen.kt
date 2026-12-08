package com.starryskyehk.flashgauge.ui.history

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.starryskyehk.flashgauge.FlashGaugeViewModel
import com.starryskyehk.flashgauge.model.HistoryRecord
import com.starryskyehk.flashgauge.model.RecordPayload
import com.starryskyehk.flashgauge.model.ReferenceBaseline
import com.starryskyehk.flashgauge.service.DeviceInfoService
import com.starryskyehk.flashgauge.service.DriveProfile
import com.starryskyehk.flashgauge.ui.benchmark.BenchmarkResultSection
import com.starryskyehk.flashgauge.ui.diagnostics.DiagnosticsResultSection
import com.starryskyehk.flashgauge.ui.stress.OccupancyResultCard
import com.starryskyehk.flashgauge.ui.stress.StressResultCard
import com.starryskyehk.flashgauge.ui.theme.FGCard
import com.starryskyehk.flashgauge.ui.theme.FGColors
import com.starryskyehk.flashgauge.ui.theme.FGFormat
import com.starryskyehk.flashgauge.ui.theme.StatusPill
import kotlin.math.max

@Composable
fun HistoryScreen(vm: FlashGaugeViewModel) {
    val context = LocalContext.current
    var selectedDriveId by remember { mutableStateOf<String?>(null) }
    var detailRecord by remember { mutableStateOf<HistoryRecord?>(null) }
    var showCompare by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }

    val records = if (selectedDriveId == null) {
        vm.historyRecords
    } else {
        vm.historyRecords.filter { it.targetId == selectedDriveId }
    }

    val internalMeta = vm.targets.firstOrNull()?.metadata
    val thermal = DeviceInfoService.currentThermalLevel(context)
    val (_, tempC) = DeviceInfoService.batteryInfo(context)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Device Header
        FGCard(elevated = true) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.PhoneAndroid, contentDescription = null, tint = FGColors.ReadCyan)
                    Spacer(Modifier.width(8.dp))
                    Text(DeviceInfoService.friendlyDeviceName(), color = FGColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
                StatusPill("热 L$thermal · ${String.format("%.1f°C", tempC)}", FGColors.thermalColor(thermal))
            }
            Spacer(Modifier.height(4.dp))
            Text("主机 USB 能力：${DeviceInfoService.hostUSBPortSpec(context).displayName}", color = FGColors.ReadCyan, fontSize = 12.sp)
            if (internalMeta != null && internalMeta.totalBytes > 0) {
                Text(
                    "机身内置存储：已用 ${FGFormat.bytes(internalMeta.usedBytes)} / 总 ${FGFormat.bytes(internalMeta.totalBytes)} (${String.format("%.1f%%", internalMeta.occupancyPercent)})",
                    color = FGColors.TextSecondary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
        }

        // Toolbar Actions
        if (vm.historyRecords.isNotEmpty()) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (vm.historyRecords.size >= 2) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(FGColors.CardElevated)
                            .clickable { showCompare = true }
                            .padding(vertical = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.CompareArrows, contentDescription = null, tint = FGColors.ReadCyan)
                        Spacer(Modifier.width(6.dp))
                        Text("对比两条记录", color = FGColors.ReadCyan, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(FGColors.Crimson.copy(alpha = 0.14f))
                        .clickable { showClearConfirm = true }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.DeleteSweep, contentDescription = null, tint = FGColors.Crimson)
                    Spacer(Modifier.width(4.dp))
                    Text("清空", color = FGColors.Crimson, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // Drive Profiles Carousel
        if (vm.driveProfiles.isNotEmpty()) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("存储设备档案 (${vm.driveProfiles.size})", color = FGColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                if (selectedDriveId != null) {
                    Text("显示全部", color = FGColors.ReadCyan, fontSize = 12.sp, modifier = Modifier.clickable { selectedDriveId = null })
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                vm.driveProfiles.forEach { profile ->
                    ProfileCard(profile, selectedDriveId == profile.id) {
                        selectedDriveId = if (selectedDriveId == profile.id) null else profile.id
                    }
                }
            }

            TrendCard(records)
            ReferenceTiersCard(vm.driveProfiles.firstOrNull { it.id == selectedDriveId } ?: vm.driveProfiles.first())
        }

        Text("历史测试记录 (${records.size})", color = FGColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)

        if (records.isEmpty()) {
            FGCard {
                Text(
                    "尚无测试记录，完成任意测速、压力或场景测试后将自动建立设备性能档案。",
                    color = FGColors.TextMuted,
                    fontSize = 12.sp
                )
            }
        } else {
            records.forEach { rec ->
                FGCard(modifier = Modifier.clickable { detailRecord = rec }) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(rec.payload.categoryTitle, color = FGColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                StatusPill(rec.targetName, if (rec.isExternal) FGColors.WriteEmerald else FGColors.ReadCyan)
                            }
                            Spacer(Modifier.height(3.dp))
                            Text(headlineMetric(rec), color = FGColors.TextSecondary, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                            Text(
                                "${FGFormat.dateFull(rec.timestampEpochMs)} · 占用 ${rec.deviceSnapshot.occupancyPercent.toInt()}%",
                                color = FGColors.TextMuted,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = "删除",
                            tint = FGColors.TextMuted,
                            modifier = Modifier.clickable { vm.deleteRecord(rec.id) }.padding(6.dp)
                        )
                    }
                }
            }
        }
    }

    detailRecord?.let { rec ->
        RecordDetailDialog(
            record = rec,
            onExport = { vm.recordForExport = rec },
            onDismiss = { detailRecord = null }
        )
    }

    if (showCompare) {
        CompareRecordsDialog(records = vm.historyRecords) { showCompare = false }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            containerColor = FGColors.Card,
            title = { Text("确认清空历史档案？", color = FGColors.TextPrimary) },
            text = { Text("将永久删除本地保存的全部设备测速与压力历史记录。", color = FGColors.TextSecondary) },
            confirmButton = {
                TextButton(onClick = {
                    vm.clearAllHistory()
                    selectedDriveId = null
                    showClearConfirm = false
                }) {
                    Text("清空", color = FGColors.Crimson, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) { Text("取消", color = FGColors.TextSecondary) }
            }
        )
    }
}

@Composable
private fun ProfileCard(profile: DriveProfile, selected: Boolean, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .width(205.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) FGColors.CardElevated else FGColors.Card)
            .border(if (selected) 1.5.dp else 1.dp, if (selected) FGColors.ReadCyan else FGColors.Border, RoundedCornerShape(14.dp))
            .clickable { onClick() }
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(if (profile.isExternal) Icons.Default.SdStorage else Icons.Default.PhoneAndroid, contentDescription = null, tint = if (profile.isExternal) FGColors.WriteEmerald else FGColors.ReadCyan)
            Text(profile.displayName, color = FGColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StatusPill(profile.fileSystemType, FGColors.ReadCyan)
            profile.latestNANDType?.let { StatusPill(it.shortBadge, FGColors.nandColor(it)) }
        }
        val r = profile.bestSeqReadMBps?.let { "读${it.toInt()}" } ?: "读--"
        val w = profile.bestSeqWriteMBps?.let { "写${it.toInt()}" } ?: "写--"
        Text("$r / $w MB/s", color = FGColors.TextSecondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
        Text("共 ${profile.runCount} 次记录", color = FGColors.TextMuted, fontSize = 10.sp)
    }
}

@Composable
private fun TrendCard(records: List<HistoryRecord>) {
    val chronological = records.sortedBy { it.timestampEpochMs }
    val reads = chronological.mapNotNull { (it.payload as? RecordPayload.Benchmark)?.result?.seqRead?.median }
    val writes = chronological.mapNotNull { (it.payload as? RecordPayload.Benchmark)?.result?.seqWrite?.median }

    FGCard {
        Text("历史速度演化趋势", color = FGColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        if (reads.size < 2 && writes.size < 2) {
            Text("至少需要 2 条基准测速记录来绘制历史趋势曲线。", color = FGColors.TextMuted, fontSize = 11.sp)
        } else {
            val maxV = max(100.0, max(reads.maxOrNull() ?: 0.0, writes.maxOrNull() ?: 0.0) * 1.15)
            Canvas(modifier = Modifier.fillMaxWidth().height(130.dp)) {
                val w = size.width
                val h = size.height
                fun drawSeries(vals: List<Double>, color: androidx.compose.ui.graphics.Color) {
                    if (vals.isEmpty()) return
                    val path = Path()
                    vals.forEachIndexed { i, v ->
                        val x = if (vals.size == 1) w / 2f else i.toFloat() / (vals.size - 1) * w
                        val y = h - (v / maxV).toFloat().coerceIn(0f, 1f) * h
                        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                        drawCircle(color, 6f, Offset(x, y))
                    }
                    if (vals.size >= 2) drawPath(path, color, style = Stroke(3f))
                }
                drawSeries(reads, FGColors.ReadCyan)
                drawSeries(writes, FGColors.WriteEmerald)
            }
            Text("蓝线=顺序读 · 绿线=顺序写", color = FGColors.TextSecondary, fontSize = 10.sp)
        }
    }
}

@Composable
private fun ReferenceTiersCard(profile: DriveProfile) {
    FGCard {
        Text("参考硬件梯队对照", color = FGColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        profile.bestSeqReadMBps?.let {
            Spacer(Modifier.height(4.dp))
            Text("${profile.displayName} 最佳顺序读 ${it.toInt()} MB/s", color = FGColors.ReadCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(6.dp))
        ReferenceBaseline.builtInTiers.forEach { tier ->
            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(tier.name, color = FGColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    Text(tier.notes, color = FGColors.TextMuted, fontSize = 10.sp)
                }
                Text("${tier.seqReadMBps.toInt()} / ${tier.seqWriteMBps.toInt()} MB/s", color = FGColors.TextSecondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            }
        }
    }
}

@Composable
private fun RecordDetailDialog(
    record: HistoryRecord,
    onExport: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = FGColors.Canvas,
        title = {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(record.payload.categoryTitle, color = FGColors.TextPrimary, fontWeight = FontWeight.Bold)
                Icon(Icons.Default.Share, contentDescription = "分享", tint = FGColors.ReadCyan, modifier = Modifier.clickable { onExport() })
            }
        },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                FGCard(elevated = true) {
                    Text("${record.targetName} (${record.fileSystemType})", color = FGColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Text("${record.deviceSnapshot.modelName} · Android ${record.deviceSnapshot.androidVersion}", color = FGColors.TextSecondary, fontSize = 11.sp)
                    Text("${FGFormat.dateFull(record.timestampEpochMs)} · 占用 ${String.format("%.1f%%", record.deviceSnapshot.occupancyPercent)}", color = FGColors.TextMuted, fontSize = 10.sp)
                }
                when (val p = record.payload) {
                    is RecordPayload.Benchmark -> BenchmarkResultSection(record, p.result, onExport)
                    is RecordPayload.Stress -> StressResultCard(record, p.result, onExport)
                    is RecordPayload.Occupancy -> OccupancyResultCard(p.result, onExport)
                    is RecordPayload.Diagnostics -> DiagnosticsResultSection(p.result, onExport)
                    is RecordPayload.Scenarios -> {
                        Text("综合评分 ${p.result.overallScore}/100", color = FGColors.WriteEmerald, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        p.result.items.forEach { item ->
                            FGCard {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(item.title, color = FGColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                    Text(item.primaryMetricValue, color = FGColors.ReadCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                                Text(item.verdict, color = FGColors.TextSecondary, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭", color = FGColors.ReadCyan) }
        }
    )
}

@Composable
private fun CompareRecordsDialog(records: List<HistoryRecord>, onDismiss: () -> Unit) {
    val comparable = records.filter { it.payload is RecordPayload.Benchmark || it.payload is RecordPayload.Stress }
    var idxA by remember { mutableStateOf(0) }
    var idxB by remember { mutableStateOf(if (comparable.size > 1) 1 else 0) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = FGColors.Canvas,
        title = { Text("历史性能对比", color = FGColors.TextPrimary, fontWeight = FontWeight.Bold) },
        text = {
            if (comparable.size < 2) {
                Text("至少需要 2 条“基准测速”或“压力测试”记录才可对比。", color = FGColors.TextSecondary, fontSize = 13.sp)
            } else {
                val recA = comparable[idxA]
                val recB = comparable[idxB]
                Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    FGCard {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("A (当前): ${recA.targetName} ${FGFormat.dateShort(recA.timestampEpochMs)}", color = FGColors.ReadCyan, fontSize = 12.sp, modifier = Modifier.weight(1f))
                            TextButton(onClick = { idxA = (idxA + 1) % comparable.size }) { Text("切换", color = FGColors.ReadCyan) }
                        }
                        HorizontalDivider(color = FGColors.Border)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("B (基线): ${recB.targetName} ${FGFormat.dateShort(recB.timestampEpochMs)}", color = FGColors.Amber, fontSize = 12.sp, modifier = Modifier.weight(1f))
                            TextButton(onClick = { idxB = (idxB + 1) % comparable.size }) { Text("切换", color = FGColors.Amber) }
                        }
                    }
                    CompareRow("空间占用率", String.format("%.1f%%", recA.deviceSnapshot.occupancyPercent), String.format("%.1f%%", recB.deviceSnapshot.occupancyPercent), null)
                    val pA = recA.payload
                    val pB = recB.payload
                    if (pA is RecordPayload.Benchmark && pB is RecordPayload.Benchmark) {
                        val srA = pA.result.seqRead?.median
                        val srB = pB.result.seqRead?.median
                        if (srA != null && srB != null) CompareRow("顺序读取中位数", FGFormat.mbps(srA), FGFormat.mbps(srB), pctDelta(srA, srB))
                        val swA = pA.result.seqWrite?.median
                        val swB = pB.result.seqWrite?.median
                        if (swA != null && swB != null) CompareRow("顺序写入中位数", FGFormat.mbps(swA), FGFormat.mbps(swB), pctDelta(swA, swB))
                    } else if (pA is RecordPayload.Stress && pB is RecordPayload.Stress) {
                        CompareRow("缓内峰值", FGFormat.mbps(pA.result.slcAnalysis.slcSpeedMBps), FGFormat.mbps(pB.result.slcAnalysis.slcSpeedMBps), pctDelta(pA.result.slcAnalysis.slcSpeedMBps, pB.result.slcAnalysis.slcSpeedMBps))
                        CompareRow("缓外直写", FGFormat.mbps(pA.result.slcAnalysis.postCacheSpeedMBps), FGFormat.mbps(pB.result.slcAnalysis.postCacheSpeedMBps), pctDelta(pA.result.slcAnalysis.postCacheSpeedMBps, pB.result.slcAnalysis.postCacheSpeedMBps))
                    } else {
                        Text("A 与 B 测试类型不同，请切换为相同类型进行对比。", color = FGColors.Amber, fontSize = 12.sp)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭", color = FGColors.ReadCyan) }
        }
    )
}

private fun pctDelta(cur: Double, base: Double): Double? = if (base > 0.0) (cur - base) / base * 100.0 else null

@Composable
private fun CompareRow(label: String, valA: String, valB: String, deltaPct: Double?) {
    FGCard {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, color = FGColors.TextSecondary, fontSize = 12.sp)
            deltaPct?.let {
                StatusPill(String.format("%s%.1f%%", if (it >= 0) "+" else "", it), if (it >= 0) FGColors.WriteEmerald else FGColors.Crimson)
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("A: $valA", color = FGColors.ReadCyan, fontSize = 13.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
            Text("B: $valB", color = FGColors.Amber, fontSize = 13.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
        }
    }
}

private fun headlineMetric(rec: HistoryRecord): String = when (val p = rec.payload) {
    is RecordPayload.Benchmark -> listOfNotNull(
        p.result.seqRead?.let { String.format("读 %.0f", it.median) },
        p.result.seqWrite?.let { String.format("写 %.0f", it.median) },
        (p.result.random4KReadHighQD ?: p.result.random4KReadQ1)?.let { String.format("4K读 %.0f IOPS", it.iops.median) }
    ).joinToString(" · ")
    is RecordPayload.Stress -> String.format("写 %.1fGB · 缓内 %.0f → 缓外 %.0f MB/s", p.result.totalWrittenGB, p.result.slcAnalysis.slcSpeedMBps, p.result.slcAnalysis.postCacheSpeedMBps)
    is RecordPayload.Occupancy -> p.result.degradationKneePercent?.let { String.format("%.0f%% 占用现拐点 · 写降 %.1f%%", it, p.result.seqWriteDropPercent) } ?: "满盘衰减模拟完成"
    is RecordPayload.Diagnostics -> "${p.result.estimatedTier.shortName} · 健康分 ${p.result.healthScore}/100"
    is RecordPayload.Scenarios -> "综合评分 ${p.result.overallScore}/100 · ${p.result.items.size} 项场景"
}
