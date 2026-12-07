package com.starryskyehk.flashgauge.ui.diagnostics

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.starryskyehk.flashgauge.ActiveTaskKind
import com.starryskyehk.flashgauge.FlashGaugeViewModel
import com.starryskyehk.flashgauge.model.ConnectionDiagnosisResult
import com.starryskyehk.flashgauge.model.RecordPayload
import com.starryskyehk.flashgauge.service.DeviceInfoService
import com.starryskyehk.flashgauge.ui.components.BurstJitterChart
import com.starryskyehk.flashgauge.ui.components.StorageTargetBar
import com.starryskyehk.flashgauge.ui.theme.FGCard
import com.starryskyehk.flashgauge.ui.theme.FGColors
import com.starryskyehk.flashgauge.ui.theme.FGFormat
import com.starryskyehk.flashgauge.ui.theme.StatusPill

@Composable
fun DiagnosticsScreen(
    vm: FlashGaugeViewModel,
    onMountExternal: () -> Unit
) {
    val context = LocalContext.current
    val target = vm.selectedTarget
    val hostPort = DeviceInfoService.hostUSBPortSpec(context)
    val usbHardware = DeviceInfoService.attachedUsbStorageSummary(context)
    val isRunning = vm.activeTask == ActiveTaskKind.DIAGNOSTICS

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        StorageTargetBar(
            targets = vm.targets,
            selectedTarget = target,
            statusMessage = vm.storageStatusMessage,
            isBusy = vm.isBusy,
            onSelectTarget = vm::selectTarget,
            onMountExternal = onMountExternal,
            onRemoveExternal = vm::removeExternalTarget
        )

        FGCard {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("主机端接口与 USB 硬件", color = FGColors.TextSecondary, fontSize = 11.sp)
                    Text("${DeviceInfoService.friendlyDeviceName()} · ${hostPort.displayName}", color = FGColors.ReadCyan, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    if (usbHardware != null) {
                        Text(usbHardware, color = FGColors.WriteEmerald, fontSize = 11.sp)
                    }
                }
                if (!target.isExternal) {
                    Button(
                        onClick = onMountExternal,
                        enabled = !vm.isBusy,
                        colors = ButtonDefaults.buttonColors(containerColor = FGColors.WriteEmerald, contentColor = FGColors.Canvas)
                    ) {
                        Text("挂载 U盘/SSD", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            if (!target.isExternal) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "提示：当前选中的是手机内置存储。连接 USB-C OTG 读卡器或外置 SSD 后，点击右上角“挂载 U盘/SSD”并选中外置卷根目录，即可诊断线缆降速、供电微卡顿与文件系统。",
                    color = FGColors.Amber,
                    fontSize = 11.sp
                )
            } else {
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    InfoTag("文件系统", target.metadata.fileSystemType)
                    InfoTag("最大单文件", if (target.metadata.isFAT32Limited) "4 GB 上限" else "无 4GB 限制")
                    InfoTag("写入权限", if (target.metadata.isReadOnly) "只读" else "可读写")
                }
            }
        }

        if (isRunning && vm.diagnosticsProgress != null) {
            val prog = vm.diagnosticsProgress!!
            FGCard(elevated = true) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    StatusPill(prog.stepName, FGColors.WriteEmerald)
                    if (prog.liveMBps > 0) {
                        Text(FGFormat.mbps(prog.liveMBps), color = FGColors.ReadCyan, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                    }
                }
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(progress = { prog.fractionCompleted.toFloat().coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth(), color = FGColors.WriteEmerald)
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = vm::cancelActiveTask,
                    colors = ButtonDefaults.buttonColors(containerColor = FGColors.Crimson),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("终止诊断")
                }
            }
        } else {
            Button(
                onClick = vm::startConnectionDiagnostics,
                enabled = !vm.isBusy,
                colors = ButtonDefaults.buttonColors(containerColor = FGColors.WriteEmerald, contentColor = FGColors.Canvas),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().height(50.dp)
            ) {
                Icon(Icons.Default.HealthAndSafety, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(if (vm.isBusy) "其他任务进行中..." else "开始外设连接质量诊断", fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
        }

        val rec = vm.latestDiagnosticsRecord
        val payload = rec?.payload as? RecordPayload.Diagnostics
        if (rec != null && payload != null) {
            DiagnosticsResultSection(payload.result) { vm.recordForExport = rec }
        }
    }
}

@Composable
private fun InfoTag(label: String, value: String) {
    Column {
        Text(label, color = FGColors.TextMuted, fontSize = 10.sp)
        Text(value, color = FGColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun DiagnosticsResultSection(result: ConnectionDiagnosisResult, onExport: () -> Unit) {
    val scoreColor = when {
        result.healthScore >= 85 -> FGColors.WriteEmerald
        result.healthScore >= 65 -> FGColors.Amber
        else -> FGColors.Crimson
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FGCard(elevated = true, borderColor = scoreColor.copy(alpha = 0.45f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(modifier = Modifier.size(76.dp), contentAlignment = Alignment.Center) {
                    Canvas(modifier = Modifier.size(76.dp)) {
                        val s = Stroke(width = 8.dp.toPx(), cap = StrokeCap.Round)
                        drawArc(FGColors.Border, 0f, 360f, false, style = s)
                        drawArc(scoreColor, -90f, 360f * (result.healthScore / 100f), false, style = s)
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("${result.healthScore}", color = scoreColor, fontSize = 22.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                        Text("健康分", color = FGColors.TextSecondary, fontSize = 10.sp)
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        StatusPill(result.estimatedTier.shortName, scoreColor)
                        Icon(Icons.Default.Share, contentDescription = null, tint = FGColors.ReadCyan, modifier = Modifier.clickable { onExport() })
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(result.estimatedTier.displayName, color = FGColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text(String.format("峰值 读 %.0f / 写 %.0f MB/s", result.peakSeqReadMBps, result.peakSeqWriteMBps), color = FGColors.ReadCyan, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }

        if (result.cableBottleneckSuspected || result.hostPortBottleneck) {
            FGCard(borderColor = FGColors.Amber.copy(alpha = 0.5f)) {
                Row(verticalAlignment = Alignment.Top) {
                    Icon(Icons.Default.Warning, contentDescription = null, tint = FGColors.Amber)
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(if (result.cableBottleneckSuspected) "检测到线缆 / 扩展坞降速瓶颈" else "受限于手机端 USB 总线标准", color = FGColors.Amber, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(2.dp))
                        Text(result.verdict, color = FGColors.TextPrimary, fontSize = 12.sp)
                    }
                }
            }
        } else {
            FGCard { Text(result.verdict, color = FGColors.TextPrimary, fontSize = 12.sp) }
        }

        if (result.burstSamples.isNotEmpty()) {
            FGCard {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("80×1MB 突发延迟抖动与供电稳定性", color = FGColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    StatusPill(
                        "卡顿 ${result.stutterCount} 次 · P99 ${String.format("%.1fms", result.burstLatencyP99Ms)}",
                        if (result.stutterCount >= 2) FGColors.Crimson else FGColors.WriteEmerald
                    )
                }
                Spacer(Modifier.height(8.dp))
                BurstJitterChart(result.burstSamples)
                Spacer(Modifier.height(6.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(String.format("平均延迟 %.2f ms", result.burstLatencyAvgMs), color = FGColors.TextMuted, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    Text(String.format("速度抖动 CV %.1f%%", result.jitterCVPercent), color = FGColors.TextMuted, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }

        FGCard {
            Text("文件系统审计、SAF 通道与外录检查", color = FGColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            result.fileSystemAudit.forEach { line ->
                Row(modifier = Modifier.padding(vertical = 2.dp)) {
                    Icon(Icons.Default.VerifiedUser, contentDescription = null, tint = FGColors.ReadCyan, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(line, color = FGColors.TextPrimary, fontSize = 12.sp)
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(result.safOverheadNote, color = FGColors.TextMuted, fontSize = 11.sp)
            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = FGColors.Border)
            Text(result.videoReadiness.bottleneckNote, color = if (result.videoReadiness.supports4K60) FGColors.WriteEmerald else FGColors.Amber, fontSize = 12.sp)
        }

        FGCard {
            Text("诊断与优化建议", color = FGColors.WriteEmerald, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            result.recommendations.forEach { rec ->
                Text("• $rec", color = FGColors.TextPrimary, fontSize = 12.sp, modifier = Modifier.padding(vertical = 2.dp))
            }
        }
    }
}
