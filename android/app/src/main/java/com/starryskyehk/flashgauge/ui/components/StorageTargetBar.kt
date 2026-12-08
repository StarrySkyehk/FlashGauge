package com.starryskyehk.flashgauge.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.starryskyehk.flashgauge.model.StorageTarget
import com.starryskyehk.flashgauge.ui.theme.FGCard
import com.starryskyehk.flashgauge.ui.theme.FGColors
import com.starryskyehk.flashgauge.ui.theme.FGFormat
import com.starryskyehk.flashgauge.ui.theme.StatusPill

@Composable
fun StorageTargetBar(
    targets: List<StorageTarget>,
    selectedTarget: StorageTarget,
    statusMessage: String?,
    isBusy: Boolean,
    onSelectTarget: (String) -> Unit,
    onMountExternal: () -> Unit,
    onRemoveExternal: (String) -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val meta = selectedTarget.metadata

    FGCard(elevated = true) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !isBusy) { menuExpanded = true },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (selectedTarget.isExternal) Icons.Default.SdStorage else Icons.Default.PhoneAndroid,
                        contentDescription = null,
                        tint = if (selectedTarget.isExternal) FGColors.WriteEmerald else FGColors.ReadCyan,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = selectedTarget.displayName,
                                color = FGColors.TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            StatusPill(
                                text = meta.fileSystemType,
                                color = if (meta.isReadOnly) FGColors.Crimson else FGColors.ReadCyan
                            )
                        }
                        Text(
                            text = if (meta.totalBytes > 0) {
                                "可用 ${FGFormat.bytes(meta.availableBytes)} / 总 ${FGFormat.bytes(meta.totalBytes)} (${meta.occupancyPercent.toInt()}% 已用)"
                            } else {
                                "外接存储已挂载（点击测速刷新）"
                            },
                            color = FGColors.TextSecondary,
                            fontSize = 11.sp
                        )
                    }
                    Icon(
                        imageVector = Icons.Default.UnfoldMore,
                        contentDescription = "切换存储",
                        tint = FGColors.TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }

                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    modifier = Modifier.background(FGColors.CardElevated)
                ) {
                    targets.forEach { item ->
                        DropdownMenuItem(
                            text = { Text(item.displayName, color = FGColors.TextPrimary) },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (item.isExternal) Icons.Default.SdStorage else Icons.Default.PhoneAndroid,
                                    contentDescription = null,
                                    tint = if (item.isExternal) FGColors.WriteEmerald else FGColors.ReadCyan
                                )
                            },
                            trailingIcon = {
                                if (item.id == selectedTarget.id) {
                                    Icon(Icons.Default.Check, contentDescription = null, tint = FGColors.ReadCyan)
                                }
                            },
                            onClick = {
                                menuExpanded = false
                                onSelectTarget(item.id)
                            }
                        )
                    }
                    HorizontalDivider(color = FGColors.Border)
                    DropdownMenuItem(
                        text = { Text("挂载外接存储 (USB-C / OTG / SD)...", color = FGColors.ReadCyan) },
                        leadingIcon = { Icon(Icons.Default.AddCircle, contentDescription = null, tint = FGColors.ReadCyan) },
                        onClick = {
                            menuExpanded = false
                            onMountExternal()
                        }
                    )
                    if (selectedTarget.isExternal && selectedTarget.treeUriString != null) {
                        DropdownMenuItem(
                            text = { Text("移除当前外接挂载", color = FGColors.Crimson) },
                            leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, tint = FGColors.Crimson) },
                            onClick = {
                                menuExpanded = false
                                onRemoveExternal(selectedTarget.id)
                            }
                        )
                    }
                }
            }

            Spacer(Modifier.width(8.dp))

            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(FGColors.ReadCyan.copy(alpha = 0.14f))
                    .clickable(enabled = !isBusy) { onMountExternal() }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.Usb, contentDescription = null, tint = FGColors.ReadCyan, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text("外接盘", color = FGColors.ReadCyan, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        if (meta.totalBytes > 0) {
            Spacer(Modifier.height(8.dp))
            val pct = (meta.occupancyPercent / 100.0).toFloat().coerceIn(0.02f, 1f)
            val barColor = when {
                pct > 0.85f -> FGColors.Amber
                selectedTarget.isExternal -> FGColors.WriteEmerald
                else -> FGColors.ReadCyan
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(CircleShape)
                    .background(FGColors.Border)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(pct)
                        .height(5.dp)
                        .clip(CircleShape)
                        .background(barColor)
                )
            }
        }

        if (meta.isReadOnly) {
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Lock, contentDescription = null, tint = FGColors.Amber, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(6.dp))
                Text("只读卷（如 NTFS 或写保护卡）：仅支持只读测速与链路检查。", color = FGColors.Amber, fontSize = 11.sp)
            }
        } else if (!statusMessage.isNullOrBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(statusMessage, color = FGColors.TextSecondary, fontSize = 11.sp, maxLines = 2)
        }
    }
}
