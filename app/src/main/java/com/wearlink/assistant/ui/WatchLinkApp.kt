package com.wearlink.assistant.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wearlink.assistant.WatchViewModel
import com.wearlink.assistant.core.AdbRepository
import com.wearlink.assistant.data.ApkMeta
import com.wearlink.assistant.ui.components.GradientButton
import com.wearlink.assistant.ui.screens.AppsScreen
import com.wearlink.assistant.ui.screens.ConnectScreen
import com.wearlink.assistant.ui.screens.DashboardScreen
import com.wearlink.assistant.ui.screens.LibraryScreen
import com.wearlink.assistant.ui.screens.TerminalScreen
import com.wearlink.assistant.ui.theme.Brand
import com.wearlink.assistant.ui.theme.ThemeMode
import com.wearlink.assistant.ui.theme.WatchLinkTheme

private data class BottomItem(val label: String, val icon: ImageVector)

@Composable
fun WatchLinkApp(vm: WatchViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()

    WatchLinkTheme(state.themeMode) {
        val view = LocalView.current
        val lightIcons = state.themeMode == ThemeMode.LIGHT
        LaunchedEffect(lightIcons) {
            val window = view.context.findActivity()?.window ?: return@LaunchedEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = lightIcons
                isAppearanceLightNavigationBars = lightIcons
            }
        }

        val snackbarHostState = remember { SnackbarHostState() }
        var tab by rememberSaveable { mutableIntStateOf(0) }

        // 连接成功后自动切到「我的手表」，但只在用户还停留在连接页时才跳，
        // 否则重连时会把正在用终端的用户打断
        LaunchedEffect(state.isConnected) {
            if (state.isConnected && tab == 0) tab = 1
        }

        LaunchedEffect(Unit) {
            vm.events.collect { message ->
                snackbarHostState.currentSnackbarData?.dismiss()
                snackbarHostState.showSnackbar(message)
            }
        }

        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            Scaffold(
                modifier = Modifier.imePadding(),
                containerColor = MaterialTheme.colorScheme.background,
                snackbarHost = {
                    SnackbarHost(snackbarHostState) { data ->
                        Snackbar(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.padding(16.dp)
                        ) {
                            Text(data.visuals.message, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                },
                bottomBar = {
                    WatchBottomBar(current = tab, onSelect = { tab = it })
                }
            ) { inner ->
                Box(Modifier.fillMaxSize().padding(inner)) {
                    when (tab) {
                        0 -> ConnectScreen(vm) { tab = 1 }
                        1 -> DashboardScreen(
                            vm = vm,
                            onGoConnect = { tab = 0 },
                            onOpenLibrary = { tab = 2 },
                            onOpenApps = { tab = 3 },
                            onOpenTerminal = { tab = 4 }
                        )
                        2 -> LibraryScreen(vm)
                        3 -> AppsScreen(vm) { tab = 0 }
                        else -> TerminalScreen(vm) { tab = 0 }
                    }
                }
            }

            val meta = state.pendingApk
            if (meta != null) {
                InstallConfirmDialog(
                    meta = meta,
                    watchName = state.device?.displayName ?: "手表",
                    watchSdk = state.info?.sdk ?: 0,
                    onConfirm = vm::confirmInstall,
                    onDismiss = vm::dismissApk
                )
            }

            if (state.installing || state.downloading) {
                val progress = state.installProgress
                ProgressOverlay(
                    title = when {
                        state.downloading -> "正在下载安装包"
                        else -> "正在安装到手表"
                    },
                    subtitle = state.installLabel,
                    progress = progress
                )
            } else if (state.busy != null || state.parsingApk) {
                ProgressOverlay(
                    title = if (state.parsingApk) "正在解析 APK" else state.busy ?: "",
                    subtitle = null,
                    progress = null
                )
            }
        }
    }
}

@Composable
private fun WatchBottomBar(current: Int, onSelect: (Int) -> Unit) {
    val items = listOf(
        BottomItem("连接", Icons.Rounded.Wifi),
        BottomItem("手表", Icons.Rounded.Watch),
        BottomItem("应用库", Icons.Rounded.Apps),
        BottomItem("应用", Icons.AutoMirrored.Rounded.List),
        BottomItem("终端", Icons.Rounded.Terminal)
    )
    Surface(color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(Modifier.fillMaxWidth().height(60.dp)) {
                items.forEachIndexed { index, item ->
                    val selected = index == current
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clickable { onSelect(index) },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Box(
                            Modifier
                                .width(48.dp)
                                .height(26.dp)
                                .clip(RoundedCornerShape(13.dp))
                                .background(
                                    if (selected) Brand.Mint.copy(alpha = 0.13f) else Color.Transparent
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                item.icon,
                                contentDescription = item.label,
                                tint = if (selected) Brand.Mint else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(
                            item.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (selected) Brand.Mint else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InstallConfirmDialog(
    meta: ApkMeta,
    watchName: String,
    watchSdk: Int,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(24.dp),
        title = { Text("确认安装", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (meta.icon != null) {
                        Image(
                            bitmap = meta.icon.asImageBitmap(),
                            contentDescription = null,
                            modifier = Modifier
                                .size(54.dp)
                                .clip(RoundedCornerShape(16.dp))
                        )
                    } else {
                        Box(
                            Modifier
                                .size(54.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(Brand.Mint.copy(alpha = 0.15f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                meta.label.take(1),
                                style = MaterialTheme.typography.titleLarge,
                                color = Brand.Mint
                            )
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            meta.label,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1
                        )
                        Text(
                            "v${meta.versionName.ifBlank { "-" }} · ${AdbRepository.formatBytes(meta.sizeBytes)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))
                InfoLine("包名", meta.packageName)
                InfoLine("最低系统", "API ${meta.minSdk}")
                InfoLine("目标设备", watchName)
                if (watchSdk > 0) {
                    InfoLine("手表系统", "API $watchSdk")
                }

                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Badge(
                        text = if (meta.isWearApp) "手表应用" else "未声明手表特性",
                        color = if (meta.isWearApp) Brand.Success else Brand.Warning
                    )
                    if (watchSdk > 0 && meta.minSdk <= watchSdk) {
                        Badge("版本兼容", Brand.Success)
                    }
                }

                if (!meta.isWearApp) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "该 APK 未声明 android.hardware.type.watch，可能是手机应用，装到手表后可能无法启动。",
                        style = MaterialTheme.typography.labelSmall,
                        color = Brand.Warning
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Rounded.Check,
                        contentDescription = null,
                        tint = Brand.Mint,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("推送到手表", color = Brand.Mint)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    )
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(66.dp)
        )
        Text(
            value,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1
        )
    }
}

@Composable
private fun Badge(text: String, color: Color) {
    Box(
        Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(color.copy(alpha = 0.13f))
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(text, style = MaterialTheme.typography.labelSmall, color = color)
    }
}

@Composable
private fun ProgressOverlay(title: String, subtitle: String?, progress: Float?) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.62f))
            // 吃掉所有点击，避免安装/下载过程中用户还能点到下面的按钮
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            ),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .width(280.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(MaterialTheme.colorScheme.surface)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(24.dp))
                .padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                Modifier
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(Brand.Mint.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    strokeWidth = 2.4.dp,
                    color = Brand.Mint
                )
            }
            Spacer(Modifier.height(14.dp))
            Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
            Spacer(Modifier.height(16.dp))
            if (progress != null) {
                LinearProgressIndicator(
                    progress = { progress.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(7.dp)
                        .clip(CircleShape),
                    color = Brand.Mint,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "${(progress.coerceIn(0f, 1f) * 100).toInt()}%",
                    style = MaterialTheme.typography.labelMedium,
                    color = Brand.Mint
                )
            } else {
                Text(
                    "请保持手表亮屏并停留在无线调试页面",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

/** Compose 的 LocalView.context 常常被 ContextThemeWrapper 包了一层，需要逐层拆开找 Activity。 */
private fun Context.findActivity(): Activity? {
    var current: Context = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}
