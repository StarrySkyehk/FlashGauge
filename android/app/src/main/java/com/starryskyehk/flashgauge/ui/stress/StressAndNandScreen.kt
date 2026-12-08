package com.starryskyehk.flashgauge.ui.stress

import androidx.compose.foundation.background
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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.TrendingDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.starryskyehk.flashgauge.ActiveTaskKind
import com.starryskyehk.flashgauge.FlashGaugeViewModel
import com.starryskyehk.flashgauge.model.HistoryRecord
import com.starryskyehk.flashgauge.model.OccupancyTestResult
import com.starryskyehk.flashgauge.model.RecordPayload
import com.starryskyehk.flashgauge.model.StressConfig
import com.starryskyehk.flashgauge.model.StressTestResult
import com.starryskyehk.flashgauge.ui.components.OccupancyCurveChart
import com.starryskyehk.flashgauge.ui.components.SLCCurveChart
import com.starryskyehk.flashgauge.ui.components.StorageTargetBar
import com.starryskyehk.flashgauge.ui.theme.FGCard
import com.starryskyehk.flashgauge.ui.theme.FGColors
import com.starryskyehk.flashgauge.ui.theme.FGFormat
import com.starryskyehk.flashgauge.ui.theme.StatusPill
import kotlin.math.roundToInt

private enum class StressSubTab(val title: String) {
    SUSTAINED("持续写入 & SLC"),
    OCCUPANCY("满盘衰减模拟"),
    NAND("颗粒意识报告")
}

@Composable
fun StressAndNandScreen(
    vm: FlashGaugeViewModel,
    onMountExternal: () -> Unit
) {
    var subTab by remember { mutableStateOf(StressSubTab.SUSTAINED) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        StorageTargetBar(
            targets = vm.targets,
            selectedTarget = vm.selectedTarget,
            statusMessage = vm.storageStatusMessage,
            isBusy = vm.isBusy,
            onSelectTarget = vm::selectTarget,
            onMountExternal = onMountExternal,
            onRemoveExternal = vm::removeExternalTarget
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(FGColors.Card)
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            StressSubTab.entries.forEach { tab ->
                val active = subTab == tab
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(9.dp))
                        .background(if (active) FGColors.CardElevated else Color.Transparent)
                        .clickable { subTab = tab }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = tab.title,
                        color = if (active) FGColors.ReadCyan else FGColors.TextSecondary,
                        fontSize = 12.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium
                    )
                }
            }
        }

        when (subTab) {
            StressSubTab.SUSTAINED -> SustainedWriteSection(vm)
            StressSubTab.OCCUPANCY -> OccupancyImpactSection(vm)
            StressSubTab.NAND -> NandAwarenessSection(vm)
        }
    }
}

@Composable
private fun SustainedWriteSection(vm: FlashGaugeViewModel) {
    val cfg = vm.stressConfig
    val isRunning = vm.activeTask == ActiveTaskKind.STRESS

    FGCard {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("持续写入目标总量", color = FGColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text("${cfg.targetSizeGB.toInt()} GB", color = FGColors.Amber, fontSize = 16.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            StressConfig.targetPresetsGB.forEach { gb ->
                val selected = cfg.targetSizeGB.toInt() == gb.toInt()
                Text(
                    text = "${gb.toInt()} GB",
                    color = if (selected) FGColors.Canvas else FGColors.TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (selected) FGColors.Amber else FGColors.CardElevated)
                        .clickable(enabled = !vm.isBusy) { vm.stressConfig = cfg.copy(targetSizeGB = gb) }
                        .padding(horizontal = 11.dp, vertical = 6.dp)
                )
            }
        }
        Slider(
            value = cfg.targetSizeGB.toFloat(),
            onValueChange = { if (!vm.isBusy) vm.stressConfig = cfg.copy(targetSizeGB = it.roundToInt().toDouble()) },
            valueRange = 2f..100f,
            colors = SliderDefaults.colors(thumbColor = FGColors.Amber, activeTrackColor = FGColors.Amber)
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("单次写入块大小", color = FGColors.TextSecondary, fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StressConfig.blockSizeOptionsMB.forEach { mb ->
                    val active = cfg.blockSizeMB == mb
                    Text(
                        text = "${mb}M",
                        color = if (active) FGColors.Canvas else FGColors.TextPrimary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (active) FGColors.ReadCyan else FGColors.CardElevated)
                            .clickable(enabled = !vm.isBusy) { vm.stressConfig = cfg.copy(blockSizeMB = mb) }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("滚动窗口耐力模式（空间不足时循环覆盖）", color = FGColors.TextPrimary, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Switch(
                checked = cfg.rollingWindowMode,
                onCheckedChange = { if (!vm.isBusy) vm.stressConfig = cfg.copy(rollingWindowMode = it) }
            )
        }
        if (cfg.rollingWindowMode) {
            Text("保留窗口大小：${cfg.rollingWindowGB.toInt()} GB", color = FGColors.TextSecondary, fontSize = 11.sp)
            Slider(
                value = cfg.rollingWindowGB.toFloat(),
                onValueChange = { if (!vm.isBusy) vm.stressConfig = cfg.copy(rollingWindowGB = it.roundToInt().toDouble()) },
                valueRange = 2f..16f
            )
        } else {
            Text(
                "全分配模式保留分片直至测试结束，确保迫使新块写入以精准触发 SLC 缓存耗尽拐点；超出可用空间时自动安全截断。",
                color = FGColors.TextMuted,
                fontSize = 11.sp
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("热状态达到严重告警 (Critical) 时自动停止", color = FGColors.TextPrimary, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Switch(
                checked = cfg.pauseOnCriticalThermal,
                onCheckedChange = { if (!vm.isBusy) vm.stressConfig = cfg.copy(pauseOnCriticalThermal = it) }
            )
        }
    }

    if (isRunning && vm.stressProgress != null) {
        val prog = vm.stressProgress!!
        FGCard(elevated = true, borderColor = FGColors.Amber.copy(alpha = 0.5f)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                StatusPill(prog.statusMessage, FGColors.Amber)
                StatusPill("热状态 L${prog.thermalLevel}", FGColors.thermalColor(prog.thermalLevel))
            }
            Spacer(Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Text("瞬时速度", color = FGColors.TextSecondary, fontSize = 10.sp)
                    Text(FGFormat.mbps(prog.instantMBps), color = FGColors.ReadCyan, fontSize = 18.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("累计均速", color = FGColors.TextSecondary, fontSize = 10.sp)
                    Text(FGFormat.mbps(prog.rollingAvgMBps), color = FGColors.WriteEmerald, fontSize = 18.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("已写入", color = FGColors.TextSecondary, fontSize = 10.sp)
                    Text(String.format("%.2f / %.1f GB", prog.writtenGB, prog.targetGB), color = FGColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                }
            }
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { (prog.writtenGB / prog.targetGB.coerceAtLeast(0.1)).toFloat().coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
                color = FGColors.Amber,
                trackColor = FGColors.Border
            )
            Spacer(Modifier.height(10.dp))
            SLCCurveChart(prog.samples, null, height = 180.dp)
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = vm::cancelActiveTask,
                colors = ButtonDefaults.buttonColors(containerColor = FGColors.Crimson),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Stop, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("立即终止并删除临时分片")
            }
        }
    } else {
        Button(
            onClick = { vm.startStressTest() },
            enabled = !vm.isBusy,
            colors = ButtonDefaults.buttonColors(containerColor = FGColors.Amber, contentColor = FGColors.Canvas),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().height(50.dp)
        ) {
            Icon(Icons.Default.LocalFireDepartment, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(
                if (vm.isBusy) "其他任务进行中..." else "开始 ${cfg.targetSizeGB.toInt()} GB 持续写入探测",
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }

    val rec = vm.latestStressRecord
    val payload = rec?.payload as? RecordPayload.Stress
    if (rec != null && payload != null) {
        StressResultCard(rec, payload.result) {
            vm.recordForExport = rec
        }
    }
}

@Composable
fun StressResultCard(
    record: HistoryRecord,
    result: StressTestResult,
    onExport: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FGCard {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("SLC 缓存耗尽与缓外真实速度报告", color = FGColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Text(
                        String.format("共写入 %.2f GB · 用时 %s · 峰值热状态 L%d", result.totalWrittenGB, FGFormat.duration(result.durationSeconds), result.peakThermalLevel),
                        color = FGColors.TextSecondary,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
                Icon(
                    Icons.Default.Share,
                    contentDescription = "分享",
                    tint = FGColors.ReadCyan,
                    modifier = Modifier.clickable { onExport() }.padding(6.dp)
                )
            }
            Spacer(Modifier.height(10.dp))
            SLCCurveChart(result.samples, result.slcAnalysis, height = 200.dp)
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SmallMetricBox("缓内峰值", FGFormat.mbps(result.slcAnalysis.slcSpeedMBps), FGColors.WriteEmerald, Modifier.weight(1f))
            SmallMetricBox("缓外真实直写", FGFormat.mbps(result.slcAnalysis.postCacheSpeedMBps), if (result.slcAnalysis.exhaustionDetected) FGColors.Amber else FGColors.ReadCyan, Modifier.weight(1f))
            SmallMetricBox(
                "缓存耗尽点",
                result.slcAnalysis.exhaustionPointGB?.let { String.format("%.2f GB", it) } ?: "未触发",
                if (result.slcAnalysis.exhaustionDetected) FGColors.Crimson else FGColors.TextSecondary,
                Modifier.weight(1f)
            )
        }

        FGCard {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusPill(
                    if (result.slcAnalysis.exhaustionDetected) String.format("跌落 %.1f%%", result.slcAnalysis.dropPercent) else "全程稳态",
                    if (result.slcAnalysis.exhaustionDetected) FGColors.Amber else FGColors.WriteEmerald
                )
                if (result.slcAnalysis.thermalConfounderDetected) StatusPill("含温升叠加密集", FGColors.Crimson)
                if (result.stoppedForThermal) StatusPill("热保护提前结束", FGColors.Crimson)
            }
            Spacer(Modifier.height(8.dp))
            Text(result.slcAnalysis.summary, color = FGColors.TextPrimary, fontSize = 12.sp, lineHeight = 18.sp)
            Spacer(Modifier.height(4.dp))
            Text(result.slcAnalysis.recommendation, color = FGColors.TextSecondary, fontSize = 12.sp, lineHeight = 17.sp)
        }

        FGCard(elevated = true) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Text("关联颗粒意识推断", color = FGColors.TextSecondary, fontSize = 11.sp)
                    Text(result.nandReport.inferredType.displayName, color = FGColors.nandColor(result.nandReport.inferredType), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
                StatusPill("置信度 ${result.nandReport.confidencePercent}%", FGColors.nandColor(result.nandReport.inferredType))
            }
        }
    }
}

@Composable
private fun OccupancyImpactSection(vm: FlashGaugeViewModel) {
    val meta = vm.selectedTarget.metadata
    val isRunning = vm.activeTask == ActiveTaskKind.OCCUPANCY
    var showConfirm by remember { mutableStateOf(false) }
    val checkpoints = listOf(60.0, 70.0, 80.0, 85.0, 90.0, 93.0)

    FGCard {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("当前占用状态", color = FGColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(String.format("%.1f%% 已用", meta.occupancyPercent), color = FGColors.ReadCyan, fontSize = 14.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "原理：先在当前占用率测量基准顺序与 4K 性能，随后逐级写入不可压缩数据提高占用率并重测，绘制真实的“满盘衰减曲线”与性能拐点。",
            color = FGColors.TextSecondary,
            fontSize = 12.sp
        )
        Spacer(Modifier.height(10.dp))
        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            checkpoints.forEach { pct ->
                val disabled = pct <= meta.occupancyPercent + 2.0
                val selected = pct in vm.occupancyCheckpoints
                Text(
                    text = "${pct.toInt()}%",
                    color = when {
                        disabled -> FGColors.TextMuted
                        selected -> FGColors.Canvas
                        else -> FGColors.TextPrimary
                    },
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(
                            when {
                                disabled -> FGColors.CardElevated.copy(alpha = 0.4f)
                                selected -> FGColors.WriteEmerald
                                else -> FGColors.CardElevated
                            }
                        )
                        .clickable(enabled = !disabled && !vm.isBusy) { vm.toggleOccupancyCheckpoint(pct) }
                        .padding(horizontal = 12.dp, vertical = 7.dp)
                )
            }
        }
    }

    if (isRunning && vm.occupancyProgress != null) {
        val prog = vm.occupancyProgress!!
        FGCard(elevated = true, borderColor = FGColors.ReadCyan.copy(alpha = 0.45f)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                StatusPill(prog.stageName, FGColors.ReadCyan)
                Text(String.format("%.1f%%", prog.actualOccupancyPercent), color = FGColors.Amber, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
            }
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(progress = { prog.fractionCompleted.toFloat().coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth(), color = FGColors.ReadCyan)
            if (prog.completedPoints.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                OccupancyCurveChart(prog.completedPoints)
            }
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = vm::cancelActiveTask,
                colors = ButtonDefaults.buttonColors(containerColor = FGColors.Crimson),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Delete, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("停止模拟并立即释放全部占位空间")
            }
        }
    } else {
        Button(
            onClick = { showConfirm = true },
            enabled = !vm.isBusy,
            colors = ButtonDefaults.buttonColors(containerColor = FGColors.ReadCyan, contentColor = FGColors.Canvas),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().height(50.dp)
        ) {
            Icon(Icons.Default.TrendingDown, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(if (vm.isBusy) "其他任务进行中..." else "开始满盘衰减阶梯模拟", fontSize = 15.sp, fontWeight = FontWeight.Bold)
        }
    }

    val rec = vm.latestOccupancyRecord
    val payload = rec?.payload as? RecordPayload.Occupancy
    if (rec != null && payload != null) {
        OccupancyResultCard(payload.result) { vm.recordForExport = rec }
    }

    if (showConfirm) {
        AlertDialog(
            onDismissRequest = { showConfirm = false },
            containerColor = FGColors.Card,
            title = { Text("满盘衰减模拟安全确认", color = FGColors.TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "本测试会临时写入高熵占位数据模拟高磁盘占用，始终强制保留至少 ${if (meta.isInternal) "2.0 GB" else "512 MB"} 安全余量；无论完成、取消或强退重启均会自动删除所有占位文件。",
                    color = FGColors.TextSecondary,
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showConfirm = false
                    vm.startOccupancyTest()
                }) {
                    Text("确认开始", color = FGColors.ReadCyan, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirm = false }) {
                    Text("取消", color = FGColors.TextSecondary)
                }
            }
        )
    }
}

@Composable
fun OccupancyResultCard(result: OccupancyTestResult, onExport: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FGCard {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("满盘衰减模拟曲线与拐点分析", color = FGColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Icon(Icons.Default.Share, contentDescription = null, tint = FGColors.ReadCyan, modifier = Modifier.clickable { onExport() })
            }
            Spacer(Modifier.height(10.dp))
            OccupancyCurveChart(result.points)
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SmallMetricBox(
                "衰减拐点",
                result.degradationKneePercent?.let { String.format("%.1f%%", it) } ?: "未现拐点",
                if (result.degradationKneePercent != null) FGColors.Crimson else FGColors.WriteEmerald,
                Modifier.weight(1f)
            )
            SmallMetricBox("顺序写降幅", String.format("-%.1f%%", result.seqWriteDropPercent), if (result.seqWriteDropPercent >= 20) FGColors.Amber else FGColors.ReadCyan, Modifier.weight(1f))
            SmallMetricBox("4K 写降幅", String.format("-%.1f%%", result.rand4KWriteDropPercent), if (result.rand4KWriteDropPercent >= 20) FGColors.Amber else FGColors.ReadCyan, Modifier.weight(1f))
        }
        FGCard {
            result.points.forEach { pt ->
                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(String.format("%.1f%%", pt.actualOccupancyPercent), color = FGColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                        if (pt.isBaseline) StatusPill("基线", FGColors.ReadCyan)
                    }
                    Text(String.format("写 %.0f / 读 %.0f MB/s", pt.seqWriteMBps, pt.seqReadMBps), color = FGColors.TextSecondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    Text(String.format("4K %.0f", pt.rand4KWriteIOPS), color = FGColors.WriteEmerald, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }
        FGCard {
            Text(result.summary, color = FGColors.TextPrimary, fontSize = 12.sp)
            Spacer(Modifier.height(4.dp))
            Text(result.recommendation, color = FGColors.WriteEmerald, fontSize = 12.sp)
        }
    }
}

@Composable
private fun NandAwarenessSection(vm: FlashGaugeViewModel) {
    val activeRecord = vm.latestStressRecordForSelected()
    val payload = activeRecord?.payload as? RecordPayload.Stress

    if (vm.activeTask == ActiveTaskKind.STRESS && vm.stressProgress != null) {
        val prog = vm.stressProgress!!
        FGCard(elevated = true) {
            StatusPill("正在采集颗粒特征曲线...", FGColors.Amber)
            Spacer(Modifier.height(8.dp))
            Text(
                String.format("已写入 %.2f / %.1f GB · 当前速度 %s", prog.writtenGB, prog.targetGB, FGFormat.mbps(prog.instantMBps)),
                color = FGColors.TextPrimary,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace
            )
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(progress = { (prog.writtenGB / prog.targetGB.coerceAtLeast(0.1)).toFloat().coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth(), color = FGColors.Amber)
        }
    } else {
        Button(
            onClick = { vm.startStressTest(overrideTargetGB = 10.0) },
            enabled = !vm.isBusy,
            colors = ButtonDefaults.buttonColors(containerColor = FGColors.Violet, contentColor = FGColors.Canvas),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().height(50.dp)
        ) {
            Icon(Icons.Default.Memory, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(if (vm.isBusy) "其他任务进行中..." else "一键启动 10GB 颗粒意识深度探测", fontSize = 15.sp, fontWeight = FontWeight.Bold)
        }
    }

    if (activeRecord != null && payload != null) {
        val report = payload.result.nandReport
        val tint = FGColors.nandColor(report.inferredType)
        FGCard(elevated = true, borderColor = tint.copy(alpha = 0.45f)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("颗粒推断结论", color = FGColors.TextSecondary, fontSize = 11.sp)
                    Text(report.inferredType.displayName, color = tint, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                }
                Column(horizontalAlignment = Alignment.End) {
                    StatusPill("置信度 ${report.confidencePercent}%", tint)
                    Spacer(Modifier.height(4.dp))
                    Text("分享报告", color = FGColors.ReadCyan, fontSize = 11.sp, modifier = Modifier.clickable { vm.recordForExport = activeRecord })
                }
            }
        }

        FGCard {
            Text("高码率视频直录兼容性 (基于缓外直写)", color = FGColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                VideoBadge("4K 30fps", report.videoReadiness.supports4K30, Modifier.weight(1f))
                VideoBadge("4K 60fps", report.videoReadiness.supports4K60, Modifier.weight(1f))
                VideoBadge("4K 120/RAW", report.videoReadiness.supports4K120OrRaw, Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            Text(report.videoReadiness.bottleneckNote, color = FGColors.TextPrimary, fontSize = 12.sp)
        }

        FGCard {
            Text("多维工程证据链", color = FGColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                report.evidence.forEach { factor ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(FGColors.CardElevated)
                            .padding(10.dp)
                    ) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(factor.title, color = FGColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            StatusPill(factor.weightLabel, FGColors.ReadCyan)
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(factor.measuredValue, color = FGColors.WriteEmerald, fontSize = 13.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                        Spacer(Modifier.height(2.dp))
                        Text(factor.interpretation, color = FGColors.TextSecondary, fontSize = 11.sp)
                    }
                }
            }
        }

        FGCard {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("健康与可用空间建议", color = FGColors.WriteEmerald, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                StatusPill("建议预留 ≥ ${report.recommendedFreeSpacePercent}% 空间", FGColors.WriteEmerald)
            }
            Spacer(Modifier.height(6.dp))
            Text(report.lifespanAdvice, color = FGColors.TextPrimary, fontSize = 12.sp, lineHeight = 17.sp)
        }

        Text(report.disclaimer, color = FGColors.TextMuted, fontSize = 11.sp, lineHeight = 15.sp)
    } else {
        FGCard {
            Text("尚未对当前卷进行颗粒探测", color = FGColors.Violet, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Text(
                "颗粒意识报告会结合“缓外直写绝对速率”、“SLC 跌落幅度”、“二段折叠效应”与“随机 4K 响应”，综合推断当前卷更接近高规格 TLC、主流 TLC 还是 QLC/入门闪存。",
                color = FGColors.TextSecondary,
                fontSize = 12.sp,
                lineHeight = 18.sp
            )
        }
    }
}

@Composable
private fun VideoBadge(label: String, ok: Boolean, modifier: Modifier = Modifier) {
    val color = if (ok) FGColors.WriteEmerald else FGColors.Crimson
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(color.copy(alpha = 0.14f))
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(if (ok) Icons.Default.CheckCircle else Icons.Default.Close, contentDescription = null, tint = color)
        Spacer(Modifier.width(4.dp))
        Text(label, color = color, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun SmallMetricBox(title: String, value: String, color: Color, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(FGColors.CardElevated)
            .padding(10.dp)
    ) {
        Text(title, color = FGColors.TextSecondary, fontSize = 10.sp)
        Spacer(Modifier.height(4.dp))
        Text(value, color = color, fontSize = 14.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, maxLines = 1)
    }
}
