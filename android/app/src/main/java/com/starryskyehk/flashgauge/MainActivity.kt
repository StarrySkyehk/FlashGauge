package com.starryskyehk.flashgauge

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cable
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.starryskyehk.flashgauge.ui.benchmark.BenchmarkScreen
import com.starryskyehk.flashgauge.ui.components.ExportReportSheet
import com.starryskyehk.flashgauge.ui.diagnostics.DiagnosticsScreen
import com.starryskyehk.flashgauge.ui.history.HistoryScreen
import com.starryskyehk.flashgauge.ui.scenarios.ScenariosScreen
import com.starryskyehk.flashgauge.ui.stress.StressAndNandScreen
import com.starryskyehk.flashgauge.ui.theme.FGColors
import com.starryskyehk.flashgauge.ui.theme.FlashGaugeTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            FlashGaugeTheme {
                FlashGaugeRoot(activity = this)
            }
        }
    }
}

private data class NavTab(val label: String, val title: String, val icon: ImageVector)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FlashGaugeRoot(
    activity: ComponentActivity,
    vm: FlashGaugeViewModel = viewModel()
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = listOf(
        NavTab("测速", "FlashGauge 基准测速", Icons.Default.Speed),
        NavTab("深度压力", "深度压力与介质洞察", Icons.Default.LocalFireDepartment),
        NavTab("外设诊断", "外接存储连接诊断", Icons.Default.Cable),
        NavTab("场景模拟", "真实场景模拟测试集", Icons.Default.PlayCircle),
        NavTab("档案历史", "设备档案与历史追踪", Icons.Default.History)
    )

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            vm.addExternalTreeUri(uri)
        }
    }

    DisposableEffect(vm.isBusy) {
        if (vm.isBusy) {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    Scaffold(
        containerColor = FGColors.Canvas,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = tabs[selectedTab].title,
                        color = FGColors.TextPrimary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = FGColors.Card)
            )
        },
        bottomBar = {
            NavigationBar(containerColor = FGColors.Card) {
                tabs.forEachIndexed { idx, tab ->
                    NavigationBarItem(
                        selected = selectedTab == idx,
                        onClick = { selectedTab = idx },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label, fontSize = 10.sp) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = FGColors.ReadCyan,
                            selectedTextColor = FGColors.ReadCyan,
                            unselectedIconColor = FGColors.TextMuted,
                            unselectedTextColor = FGColors.TextMuted,
                            indicatorColor = FGColors.ReadCyan.copy(alpha = 0.14f)
                        )
                    )
                }
            }
        }
    ) { padding ->
        Box(modifier = Modifier.padding(padding)) {
            when (selectedTab) {
                0 -> BenchmarkScreen(vm) { folderPicker.launch(null) }
                1 -> StressAndNandScreen(vm) { folderPicker.launch(null) }
                2 -> DiagnosticsScreen(vm) { folderPicker.launch(null) }
                3 -> ScenariosScreen(vm) { folderPicker.launch(null) }
                4 -> HistoryScreen(vm)
            }
        }
    }

    vm.recordForExport?.let { rec ->
        ExportReportSheet(record = rec) {
            vm.recordForExport = null
        }
    }

    vm.errorMessage?.let { msg ->
        AlertDialog(
            onDismissRequest = vm::dismissError,
            containerColor = FGColors.Card,
            title = { Text("操作提示", color = FGColors.TextPrimary, fontWeight = FontWeight.Bold) },
            text = { Text(msg, color = FGColors.TextSecondary, fontSize = 13.sp) },
            confirmButton = {
                TextButton(onClick = vm::dismissError) {
                    Text("确定", color = FGColors.ReadCyan)
                }
            }
        )
    }
}
