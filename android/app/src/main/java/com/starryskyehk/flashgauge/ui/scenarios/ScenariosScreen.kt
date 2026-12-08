package com.starryskyehk.flashgauge.ui.scenarios

import androidx.compose.foundation.background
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
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.FileCopy
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.starryskyehk.flashgauge.ActiveTaskKind
import com.starryskyehk.flashgauge.FlashGaugeViewModel
import com.starryskyehk.flashgauge.model.RecordPayload
import com.starryskyehk.flashgauge.model.ScenarioItemResult
import com.starryskyehk.flashgauge.model.ScenarioKind
import com.starryskyehk.flashgauge.ui.components.StorageTargetBar
import com.starryskyehk.flashgauge.ui.theme.FGCard
import com.starryskyehk.flashgauge.ui.theme.FGColors
import com.starryskyehk.flashgauge.ui.theme.StatusPill

@Composable
fun ScenariosScreen(
    vm: FlashGaugeViewModel,
    onMountExternal: () -> Unit
) {
    val isRunning = vm.activeTask == ActiveTaskKind.SCENARIOS
    val latestRec = vm.latestScenarioRecord
    val suite = (latestRec?.payload as? RecordPayload.Scenarios)?.result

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

        if (isRunning && vm.scenarioProgress != null) {
            val prog = vm.scenarioProgress!!
            FGCard(elevated = true) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    StatusPill(prog.statusMessage, FGColors.ReadCyan)
                    Text("${prog.completedCount} / ${prog.totalCount}", color = FGColors.WriteEmerald, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                }
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { prog.completedCount.toFloat() / prog.totalCount.coerceAtLeast(1) },
                    modifier = Modifier.fillMaxWidth(),
                    color = FGColors.ReadCyan
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = vm::cancelActiveTask,
                    colors = ButtonDefaults.buttonColors(containerColor = FGColors.Crimson),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("中止测试集")
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        if (vm.isBusy) Brush.horizontalGradient(listOf(FGColors.TextMuted, FGColors.TextMuted))
                        else Brush.horizontalGradient(listOf(FGColors.ReadCyan, FGColors.Violet))
                    )
                    .clickable(enabled = !vm.isBusy) { vm.startScenarios() }
                    .padding(vertical = 15.dp),
                contentAlignment = Alignment.Center
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.PlayCircle, contentDescription = null, tint = FGColors.Canvas)
                    Text(
                        if (vm.isBusy) "其他任务进行中..." else "一键运行全部 5 项真实场景测试",
                        color = FGColors.Canvas,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        if (suite != null && latestRec != null) {
            FGCard(elevated = true, borderColor = FGColors.ReadCyan.copy(alpha = 0.4f)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("真实体验综合评分", color = FGColors.TextSecondary, fontSize = 11.sp)
                        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                "${suite.overallScore}",
                                color = if (suite.overallScore >= 75) FGColors.WriteEmerald else FGColors.Amber,
                                fontSize = 32.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace
                            )
                            Text("/ 100", color = FGColors.TextSecondary, fontSize = 13.sp)
                        }
                        Text(suite.overallVerdict, color = FGColors.TextPrimary, fontSize = 12.sp)
                    }
                    Icon(Icons.Default.Share, contentDescription = null, tint = FGColors.ReadCyan, modifier = Modifier.clickable { vm.recordForExport = latestRec }.padding(8.dp))
                }
            }
        }

        ScenarioKind.entries.forEach { kind ->
            val item = suite?.items?.firstOrNull { it.kind == kind }
            ScenarioCard(kind, item, !vm.isBusy) {
                vm.startScenarios(listOf(kind))
            }
        }
    }
}

@Composable
private fun ScenarioCard(
    kind: ScenarioKind,
    item: ScenarioItemResult?,
    enabled: Boolean,
    onRunSingle: () -> Unit
) {
    FGCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(FGColors.ReadCyan.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(iconFor(kind), contentDescription = null, tint = FGColors.ReadCyan, modifier = Modifier.size(20.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(kind.title, color = FGColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text(kind.subtitle, color = FGColors.TextSecondary, fontSize = 11.sp)
            }
            if (item != null) {
                StatusPill(
                    "${item.score}分 · ${if (item.passed) "达标" else "受限"}",
                    if (item.passed) FGColors.WriteEmerald else FGColors.Amber
                )
            } else {
                Text(
                    "单测",
                    color = FGColors.ReadCyan,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(FGColors.ReadCyan.copy(alpha = 0.14f))
                        .clickable(enabled = enabled) { onRunSingle() }
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
        }
        if (item != null) {
            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = FGColors.Border)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(item.primaryMetricLabel, color = FGColors.TextSecondary, fontSize = 12.sp)
                Text(
                    item.primaryMetricValue,
                    color = if (item.passed) FGColors.WriteEmerald else FGColors.Amber,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
            }
            Spacer(Modifier.height(4.dp))
            item.secondaryDetails.forEach { d ->
                Text("• $d", color = FGColors.TextSecondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            }
            Spacer(Modifier.height(4.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(item.verdict, color = FGColors.TextPrimary, fontSize = 12.sp, modifier = Modifier.weight(1f))
                Text(
                    "重测",
                    color = FGColors.ReadCyan,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable(enabled = enabled) { onRunSingle() }.padding(start = 8.dp)
                )
            }
        }
    }
}

private fun iconFor(kind: ScenarioKind): ImageVector = when (kind) {
    ScenarioKind.VIDEO_4K60_STREAM -> Icons.Default.Videocam
    ScenarioKind.RAW_PHOTO_BURST -> Icons.Default.CameraAlt
    ScenarioKind.GAME_ASSET_LOAD -> Icons.Default.SportsEsports
    ScenarioKind.PHOTO_SMALL_FILES -> Icons.Default.PhotoLibrary
    ScenarioKind.LARGE_FILE_COPY -> Icons.Default.FileCopy
}
