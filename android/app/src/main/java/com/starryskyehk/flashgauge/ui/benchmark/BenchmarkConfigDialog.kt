package com.starryskyehk.flashgauge.ui.benchmark

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.starryskyehk.flashgauge.model.BenchmarkConfig
import com.starryskyehk.flashgauge.model.BenchmarkWorkload
import com.starryskyehk.flashgauge.model.IODirection
import com.starryskyehk.flashgauge.model.SyncPolicy
import com.starryskyehk.flashgauge.ui.theme.FGColors
import kotlin.math.roundToInt

@Composable
fun BenchmarkConfigDialog(
    initialConfig: BenchmarkConfig,
    onApply: (BenchmarkConfig) -> Unit,
    onDismiss: () -> Unit
) {
    var cfg by remember { mutableStateOf(initialConfig) }
    var seqMbInput by remember { mutableStateOf(initialConfig.sequentialFileSizeMB.toString()) }
    var randMbInput by remember { mutableStateOf(initialConfig.randomFileSizeMB.toString()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = FGColors.Card,
        title = {
            Text("测速参数配置", color = FGColors.TextPrimary, fontWeight = FontWeight.Bold)
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                SectionLabel("工作负载与方向")
                ChipRow(BenchmarkWorkload.entries.map { it.displayName to (cfg.workload == it) }) { idx ->
                    cfg = cfg.copy(workload = BenchmarkWorkload.entries[idx])
                }
                ChipRow(IODirection.entries.map { it.displayName to (cfg.direction == it) }) { idx ->
                    cfg = cfg.copy(direction = IODirection.entries[idx])
                }

                if (cfg.workload == BenchmarkWorkload.MIXED_IO) {
                    Text("读占比：${(cfg.mixedReadRatio * 100).toInt()}%", color = FGColors.ReadCyan, fontSize = 12.sp)
                    Slider(
                        value = cfg.mixedReadRatio.toFloat(),
                        onValueChange = { cfg = cfg.copy(mixedReadRatio = ((it * 10).roundToInt() / 10.0)) },
                        valueRange = 0.1f..0.9f,
                        colors = SliderDefaults.colors(thumbColor = FGColors.ReadCyan, activeTrackColor = FGColors.ReadCyan)
                    )
                }

                SectionLabel("顺序读写文件大小：${cfg.sequentialFileSizeMB} MB")
                ChipRow(
                    BenchmarkConfig.sequentialFileSizePresetsMB.map { mb ->
                        (if (mb >= 1024) "${mb / 1024} GB" else "$mb MB") to (cfg.sequentialFileSizeMB == mb)
                    }
                ) { idx ->
                    val mb = BenchmarkConfig.sequentialFileSizePresetsMB[idx]
                    cfg = cfg.copy(sequentialFileSizeMB = mb)
                    seqMbInput = mb.toString()
                }
                OutlinedTextField(
                    value = seqMbInput,
                    onValueChange = { txt ->
                        seqMbInput = txt
                        txt.toIntOrNull()?.let { cfg = cfg.copy(sequentialFileSizeMB = it.coerceIn(16, 16384)) }
                    },
                    label = { Text("自定义顺序大小 (16–16384 MB)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true
                )

                SectionLabel("顺序块大小：${if (cfg.sequentialBlockSizeKB >= 1024) "${cfg.sequentialBlockSizeKB / 1024} MB" else "${cfg.sequentialBlockSizeKB} KB"}")
                ChipRow(
                    BenchmarkConfig.sequentialBlockSizeOptionsKB.map { kb ->
                        (if (kb >= 1024) "${kb / 1024} MB" else "$kb KB") to (cfg.sequentialBlockSizeKB == kb)
                    }
                ) { idx ->
                    cfg = cfg.copy(sequentialBlockSizeKB = BenchmarkConfig.sequentialBlockSizeOptionsKB[idx])
                }

                SectionLabel("随机 4K 区域大小：${cfg.randomFileSizeMB} MB")
                ChipRow(
                    BenchmarkConfig.randomFileSizePresetsMB.map { mb ->
                        (if (mb >= 1024) "${mb / 1024} GB" else "$mb MB") to (cfg.randomFileSizeMB == mb)
                    }
                ) { idx ->
                    val mb = BenchmarkConfig.randomFileSizePresetsMB[idx]
                    cfg = cfg.copy(randomFileSizeMB = mb)
                    randMbInput = mb.toString()
                }
                OutlinedTextField(
                    value = randMbInput,
                    onValueChange = { txt ->
                        randMbInput = txt
                        txt.toIntOrNull()?.let { cfg = cfg.copy(randomFileSizeMB = it.coerceIn(32, 4096)) }
                    },
                    label = { Text("自定义 4K 区域 (32–4096 MB)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true
                )

                SectionLabel("4K 并发队列深度：Q${cfg.randomQueueDepth}")
                ChipRow(
                    BenchmarkConfig.randomQueueDepthOptions.map { q -> "Q$q" to (cfg.randomQueueDepth == q) }
                ) { idx ->
                    cfg = cfg.copy(randomQueueDepth = BenchmarkConfig.randomQueueDepthOptions[idx])
                }

                SwitchRow("同时测试 Q1 与高并发对比", cfg.runHighQDComparison) {
                    cfg = cfg.copy(runHighQDComparison = it)
                }

                Text("每轮 4K 采样时长：${cfg.randomDurationSeconds.toInt()} 秒", color = FGColors.ReadCyan, fontSize = 12.sp)
                Slider(
                    value = cfg.randomDurationSeconds.toFloat(),
                    onValueChange = { cfg = cfg.copy(randomDurationSeconds = it.roundToInt().toDouble()) },
                    valueRange = 2f..20f
                )

                SectionLabel("重复次数与抗抖动：${cfg.repeatCount} 次")
                ChipRow(
                    BenchmarkConfig.repeatPresets.map { n -> "${n} 次" to (cfg.repeatCount == n) }
                ) { idx ->
                    cfg = cfg.copy(repeatCount = BenchmarkConfig.repeatPresets[idx])
                }

                SwitchRow("执行预热轮次（不计入统计）", cfg.warmupPass) {
                    cfg = cfg.copy(warmupPass = it)
                }

                SectionLabel("轮间冷却时间：${cfg.cooldownSeconds} 秒")
                ChipRow(
                    BenchmarkConfig.cooldownOptions.map { sec ->
                        (if (sec == 0.0) "无等待" else "${sec}s") to (cfg.cooldownSeconds == sec)
                    }
                ) { idx ->
                    cfg = cfg.copy(cooldownSeconds = BenchmarkConfig.cooldownOptions[idx])
                }

                SectionLabel("底层落盘与缓存策略")
                ChipRow(SyncPolicy.entries.map { it.displayName to (cfg.syncPolicy == it) }) { idx ->
                    cfg = cfg.copy(syncPolicy = SyncPolicy.entries[idx])
                }
                Text(cfg.syncPolicy.shortDescription, color = FGColors.TextSecondary, fontSize = 11.sp)

                TextButton(onClick = {
                    cfg = BenchmarkConfig()
                    seqMbInput = cfg.sequentialFileSizeMB.toString()
                    randMbInput = cfg.randomFileSizeMB.toString()
                }) {
                    Text("恢复默认推荐配置", color = FGColors.Amber)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onApply(cfg.clamped()) }) {
                Text("应用", color = FGColors.ReadCyan, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = FGColors.TextSecondary)
            }
        }
    )
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, color = FGColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun ChipRow(items: List<Pair<String, Boolean>>, onSelect: (Int) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items.forEachIndexed { idx, (label, selected) ->
            Text(
                text = label,
                color = if (selected) FGColors.Canvas else FGColors.TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (selected) FGColors.ReadCyan else FGColors.CardElevated)
                    .clickable { onSelect(idx) }
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            )
        }
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = FGColors.TextPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
