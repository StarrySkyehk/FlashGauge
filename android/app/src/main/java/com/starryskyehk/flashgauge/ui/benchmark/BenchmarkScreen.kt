package com.starryskyehk.flashgauge.ui.benchmark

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
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.starryskyehk.flashgauge.ActiveTaskKind
import com.starryskyehk.flashgauge.FlashGaugeViewModel
import com.starryskyehk.flashgauge.engine.BenchmarkProgress
import com.starryskyehk.flashgauge.model.BenchmarkRunResult
import com.starryskyehk.flashgauge.model.BenchmarkWorkload
import com.starryskyehk.flashgauge.model.HistoryRecord
import com.starryskyehk.flashgauge.model.RecordPayload
import com.starryskyehk.flashgauge.ui.components.LiveSpeedChart
import com.starryskyehk.flashgauge.ui.components.MetricGaugeView
import com.starryskyehk.flashgauge.ui.components.Random4KTile
import com.starryskyehk.flashgauge.ui.components.RoundComparisonChart
import com.starryskyehk.flashgauge.ui.components.StatSummaryTile
import com.starryskyehk.flashgauge.ui.components.StorageTargetBar
import com.starryskyehk.flashgauge.ui.theme.FGCard
import com.starryskyehk.flashgauge.ui.theme.FGColors
import com.starryskyehk.flashgauge.ui.theme.FGFormat
import com.starryskyehk.flashgauge.ui.theme.StatusPill

@Composable
fun BenchmarkScreen(
    vm: FlashGaugeViewModel,
    onMountExternal: () -> Unit
) {
    var showConfig by remember { mutableStateOf(false) }
    val isRunningThis = vm.activeTask == ActiveTaskKind.BENCHMARK
    val alert = vm.degradationAlertForSelected()
    val cfg = vm.benchmarkConfig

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

        if (alert != null) {
            FGCard(borderColor = FGColors.Amber.copy(alpha = 0.45f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Warning, contentDescription = null, tint = FGColors.Amber)
                    Spacer(Modifier.width(8.dp))
                    Text(alert, color = FGColors.Amber, fontSize = 12.sp)
                }
            }
        }

        // Quick Config Card
        FGCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("测试模式", color = FGColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Row(
                    modifier = Modifier.clickable(enabled = !vm.isBusy) { showConfig = true },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Settings, contentDescription = null, tint = FGColors.ReadCyan, modifier = Modifier.padding(end = 4.dp))
                    Text("高级参数", color = FGColors.ReadCyan, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                BenchmarkWorkload.entries.forEach { mode ->
                    val selected = cfg.workload == mode
                    Text(
                        text = mode.displayName,
                        color = if (selected) FGColors.Canvas else FGColors.TextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) FGColors.ReadCyan else FGColors.CardElevated)
                            .clickable(enabled = !vm.isBusy) {
                                vm.benchmarkConfig = cfg.copy(workload = mode)
                            }
                            .padding(horizontal = 12.dp, vertical = 7.dp)
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("重复统计:", color = FGColors.TextSecondary, fontSize = 12.sp)
                listOf(3, 6).forEach { count ->
                    val active = cfg.repeatCount == count
                    Text(
                        text = "$count 次${if (count == 3) " (标准)" else " (高稳)"}",
                        color = if (active) FGColors.Canvas else FGColors.TextPrimary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (active) FGColors.WriteEmerald else FGColors.CardElevated)
                            .clickable(enabled = !vm.isBusy) {
                                vm.benchmarkConfig = cfg.copy(repeatCount = count)
                            }
                            .padding(horizontal = 9.dp, vertical = 5.dp)
                    )
                }
                Spacer(Modifier.weight(1f))
                val sizeStr = if (cfg.sequentialFileSizeMB >= 1024) "${cfg.sequentialFileSizeMB / 1024}G" else "${cfg.sequentialFileSizeMB}M"
                val blkStr = if (cfg.sequentialBlockSizeKB >= 1024) "${cfg.sequentialBlockSizeKB / 1024}M" else "${cfg.sequentialBlockSizeKB}K"
                Text(
                    text = "$sizeStr · ${blkStr}块 · ${cfg.repeatCount}轮",
                    color = FGColors.TextSecondary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.clickable(enabled = !vm.isBusy) { showConfig = true }
                )
            }
        }

        if (isRunningThis && vm.benchmarkProgress != null) {
            LiveBenchmarkHUD(vm.benchmarkProgress!!, vm.selectedTarget.isExternal) {
                vm.cancelActiveTask()
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        if (vm.isBusy) Brush.horizontalGradient(listOf(FGColors.TextMuted, FGColors.TextMuted))
                        else Brush.horizontalGradient(listOf(FGColors.ReadCyan, FGColors.WriteEmerald))
                    )
                    .clickable(enabled = !vm.isBusy) { vm.startBenchmark() }
                    .padding(vertical = 15.dp),
                contentAlignment = Alignment.Center
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, tint = FGColors.Canvas)
                    Text(
                        text = if (vm.isBusy) "其他任务进行中..." else "开始 ${cfg.repeatCount} 轮精准测速",
                        color = FGColors.Canvas,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        val rec = vm.latestBenchmarkRecord
        val payload = rec?.payload as? RecordPayload.Benchmark
        if (rec != null && payload != null) {
            BenchmarkResultSection(rec, payload.result) {
                vm.recordForExport = rec
            }
        } else if (!isRunningThis) {
            FGCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.Verified, contentDescription = null, tint = FGColors.ReadCyan)
                    Text("Android 精准抗波动测速引擎", color = FGColors.ReadCyan, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "• 采用堆外直接内存 DirectByteBuffer + POSIX Os.pread/pwrite/fdatasync 底层接口，写入不可压缩页盐高熵数据。\n" +
                        "• 默认 3/6 轮复测，输出中位数、极差与变异系数 (CV%)，杜绝单次缓存虚高与波动。\n" +
                        "• 点击顶部“外接盘”按钮可通过系统 SAF 挂载 USB-C OTG U盘、SD 卡或固态硬盘。",
                    color = FGColors.TextSecondary,
                    fontSize = 12.sp,
                    lineHeight = 18.sp
                )
            }
        }
    }

    if (showConfig) {
        BenchmarkConfigDialog(
            initialConfig = vm.benchmarkConfig,
            onApply = {
                vm.benchmarkConfig = it
                showConfig = false
            },
            onDismiss = { showConfig = false }
        )
    }
}

@Composable
private fun LiveBenchmarkHUD(
    prog: BenchmarkProgress,
    isExternal: Boolean,
    onStop: () -> Unit
) {
    FGCard(elevated = true, borderColor = FGColors.ReadCyan.copy(alpha = 0.45f)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            StatusPill(prog.phaseName, FGColors.ReadCyan)
            StatusPill("热状态 L${prog.thermalLevel}", FGColors.thermalColor(prog.thermalLevel))
        }
        Spacer(Modifier.height(10.dp))
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (prog.liveIOPS > 0) {
                MetricGaugeView(
                    value = prog.liveIOPS,
                    maxReference = 80000.0,
                    unit = "IOPS",
                    label = String.format("%.1f MB/s", prog.liveMBps),
                    tint = FGColors.WriteEmerald
                )
            } else {
                MetricGaugeView(
                    value = prog.liveMBps,
                    maxReference = if (isExternal) 1200.0 else 4200.0,
                    unit = "MB/s",
                    label = "第 ${prog.currentRound}/${prog.totalRounds} 轮",
                    tint = FGColors.ReadCyan
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        LinearProgressIndicator(
            progress = { prog.fractionCompleted.toFloat().coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth(),
            color = FGColors.ReadCyan,
            trackColor = FGColors.Border
        )
        Spacer(Modifier.height(10.dp))
        LiveSpeedChart(prog.recentSamples, FGColors.ReadCyan, height = 120.dp)
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = onStop,
            colors = ButtonDefaults.buttonColors(containerColor = FGColors.Crimson),
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.Stop, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text("停止测速并清理临时文件", fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
fun BenchmarkResultSection(
    record: HistoryRecord,
    result: BenchmarkRunResult,
    onExport: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text("最近测速结果", color = FGColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Text(
                    "用时 ${FGFormat.duration(result.totalDurationSeconds)} · 热状态 ${result.initialThermalLevel}→${result.peakThermalLevel}",
                    color = FGColors.TextSecondary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(FGColors.ReadCyan)
                    .clickable { onExport() }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.Share, contentDescription = null, tint = FGColors.Canvas)
                Spacer(Modifier.width(4.dp))
                Text("分享报告", color = FGColors.Canvas, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }

        result.seqRead?.let { StatSummaryTile("顺序读取 (Sequential Read)", it, FGColors.ReadCyan) }
        result.seqWrite?.let { StatSummaryTile("顺序写入 (Sequential Write)", it, FGColors.WriteEmerald) }
        result.mixed?.let { StatSummaryTile("混合读写 70/30", it, FGColors.Violet) }

        result.random4KReadQ1?.let { Random4KTile("随机 4K 读取 · 单队列 Q1", it, FGColors.ReadCyan) }
        result.random4KWriteQ1?.let { Random4KTile("随机 4K 写入 · 单队列 Q1", it, FGColors.WriteEmerald) }
        result.random4KReadHighQD?.let { Random4KTile("随机 4K 读取 · 高并发 Q${it.queueDepth}", it, FGColors.ReadCyan) }
        result.random4KWriteHighQD?.let { Random4KTile("随机 4K 写入 · 高并发 Q${it.queueDepth}", it, FGColors.WriteEmerald) }

        result.seqRead?.takeIf { it.samples.size >= 2 }?.let { RoundComparisonChart("顺序读取", it, FGColors.ReadCyan) }
        result.seqWrite?.takeIf { it.samples.size >= 2 }?.let { RoundComparisonChart("顺序写入", it, FGColors.WriteEmerald) }

        FGCard {
            Text("稳定性诊断与波动归因", color = FGColors.Amber, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(result.stabilityDiagnosis, color = FGColors.TextSecondary, fontSize = 12.sp, lineHeight = 17.sp)
        }
    }
}
