package com.wearlink.assistant.ui.screens

import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.BatteryFull
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wearlink.assistant.WatchViewModel
import com.wearlink.assistant.core.AdbRepository
import com.wearlink.assistant.data.DeviceInfo
import com.wearlink.assistant.data.InstallRecord
import com.wearlink.assistant.ui.components.BatteryRing
import com.wearlink.assistant.ui.components.GhostButton
import com.wearlink.assistant.ui.components.GradientButton
import com.wearlink.assistant.ui.components.MonogramAvatar
import com.wearlink.assistant.ui.components.ScreenHeader
import com.wearlink.assistant.ui.components.SectionLabel
import com.wearlink.assistant.ui.components.SurfaceCard
import com.wearlink.assistant.ui.theme.Brand
import com.wearlink.assistant.ui.theme.ThemeMode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DashboardScreen(
    vm: WatchViewModel,
    onGoConnect: () -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenApps: () -> Unit,
    onOpenTerminal: () -> Unit
) {
    val state by vm.state.collectAsStateWithLifecycle()
    var showSettings by remember { mutableStateOf(false) }

    val apkPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(vm::pickApk)
    }

    if (!state.isConnected) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
        ) {
            ScreenHeader("我的手表", "连接后这里会显示设备状态与快捷操作")
            SurfaceCard {
                Column(
                    Modifier.fillMaxWidth().padding(vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        Modifier
                            .size(72.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Rounded.Watch,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(34.dp)
                        )
                    }
                    Spacer(Modifier.height(14.dp))
                    Text("还没有连接手表", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(5.dp))
                    Text(
                        "先在「连接」页完成配对，即可安装应用与查看状态",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(16.dp))
                    GradientButton("去连接手表", Modifier.fillMaxWidth()) { onGoConnect() }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
    ) {
        ScreenHeader(
            title = "我的手表",
            subtitle = "设备状态一览",
            trailing = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconAction(Icons.Rounded.Refresh, "刷新") { vm.refreshAll() }
                    Spacer(Modifier.width(8.dp))
                    IconAction(Icons.Rounded.Settings, "设置") { showSettings = true }
                }
            }
        )

        DeviceCard(
            name = state.device?.displayName ?: "Galaxy Watch",
            ip = state.device?.ip ?: "-",
            port = state.device?.connectPort ?: 0,
            loading = state.infoLoading,
            onDisconnect = vm::disconnect
        )

        Spacer(Modifier.height(12.dp))

        val info = state.info
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SurfaceCard(Modifier.weight(1f)) {
                Text(
                    "电量",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BatteryRing(info?.battery ?: -1, info?.charging == true, Modifier.size(58.dp))
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(
                            text = when {
                                info == null -> "--"
                                info.charging -> "充电中"
                                else -> "续航可用"
                            },
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            text = "手表电量",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            SurfaceCard(Modifier.weight(1f)) {
                Text(
                    "存储",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = info?.let { AdbRepository.formatBytes(it.storageFree) } ?: "--",
                    style = MaterialTheme.typography.headlineSmall
                )
                Text(
                    text = info?.let { "可用 / 共 ${AdbRepository.formatBytes(it.storageTotal)}" } ?: "正在读取",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                StorageBar(info?.storagePercent ?: 0f)
            }
        }

        Spacer(Modifier.height(12.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SurfaceCard(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Rounded.Android,
                        contentDescription = null,
                        tint = Brand.Mint,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "系统",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = info?.androidVersion?.let { "Android $it" } ?: "--",
                    style = MaterialTheme.typography.titleLarge
                )
                Text(
                    text = info?.sdk?.takeIf { it > 0 }?.let { "API $it" } ?: "Wear OS",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            SurfaceCard(Modifier.weight(1f).clickable { onOpenApps() }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Rounded.Apps,
                        contentDescription = null,
                        tint = Brand.Blue,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "已装应用",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = info?.appCount?.toString() ?: state.apps.size.toString(),
                    style = MaterialTheme.typography.titleLarge
                )
                Text(
                    text = "点击管理",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        SectionLabel("快捷操作")
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            QuickAction(
                icon = Icons.Rounded.Add,
                label = "安装 APK",
                primary = true,
                modifier = Modifier.weight(1f)
            ) {
                apkPicker.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream"))
            }
            QuickAction(
                icon = Icons.Rounded.CleaningServices,
                label = "清理缓存",
                modifier = Modifier.weight(1f)
            ) { vm.trimCaches() }
            QuickAction(
                icon = Icons.Rounded.PhotoCamera,
                label = "手表截图",
                modifier = Modifier.weight(1f)
            ) { vm.screenshot() }
            QuickAction(
                icon = Icons.Rounded.Terminal,
                label = "终端命令",
                modifier = Modifier.weight(1f)
            ) { onOpenTerminal() }
        }

        Spacer(Modifier.height(6.dp))
        KeepAliveCard()

        SectionLabel("最近安装")
        if (state.history.isEmpty()) {
            SurfaceCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Rounded.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "还没有安装记录，去应用库挑一个吧",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            SurfaceCard(contentPadding = 0.dp) {
                state.history.take(5).forEachIndexed { index, record ->
                    HistoryRow(record)
                    if (index != state.history.take(5).lastIndex) {
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant,
                            modifier = Modifier.padding(start = 62.dp)
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        GhostButton("打开应用库", Modifier.fillMaxWidth()) { onOpenLibrary() }
        Spacer(Modifier.height(28.dp))
    }

    if (showSettings) {
        SettingsSheet(vm, onDismiss = { showSettings = false })
    }
}

@Composable
private fun IconAction(icon: androidx.compose.ui.graphics.vector.ImageVector, desc: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(36.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = desc, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun DeviceCard(
    name: String,
    ip: String,
    port: Int,
    loading: Boolean,
    onDisconnect: () -> Unit
) {
    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(Color(0xFF0B2B2A), Color(0xFF0C1B2C))
                )
            )
            .border(1.dp, Brand.Mint.copy(alpha = 0.22f), shape)
            .padding(18.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Brush.linearGradient(Brand.Gradient)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.Watch, contentDescription = null, tint = Color(0xFF04110E), modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    name,
                    style = MaterialTheme.typography.titleLarge,
                    color = Color(0xFFF4FBFA)
                )
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(Brand.Success))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (loading) "同步状态中…" else "在线 · TLS 加密通道",
                        style = MaterialTheme.typography.labelSmall,
                        color = Brand.Success
                    )
                }
            }
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = Brand.Mint
                )
            }
        }

        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "$ip:$port",
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFF9FB6C6)
            )
            Spacer(Modifier.weight(1f))
            Box(
                Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.White.copy(alpha = 0.07f))
                    .clickable(onClick = onDisconnect)
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text("断开", style = MaterialTheme.typography.labelSmall, color = Color(0xFFD5E3EA))
            }
        }
    }
}

@Composable
private fun StorageBar(percent: Float) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(5.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Box(
            Modifier
                .fillMaxWidth(percent.coerceIn(0f, 1f))
                .height(5.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(
                    if (percent > 0.85f) Brush.horizontalGradient(listOf(Brand.Danger, Brand.Danger))
                    else Brush.horizontalGradient(listOf(Brand.Mint, Brand.Blue))
                )
        )
    }
}

@Composable
private fun QuickAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    primary: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier
                .size(50.dp)
                .clip(RoundedCornerShape(17.dp))
                .background(
                    if (primary) Brush.linearGradient(Brand.Gradient)
                    else Brush.linearGradient(
                        listOf(
                            MaterialTheme.colorScheme.surfaceContainerHigh,
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        )
                    )
                )
                .border(
                    1.dp,
                    if (primary) Color.Transparent else MaterialTheme.colorScheme.outlineVariant,
                    RoundedCornerShape(17.dp)
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                icon,
                contentDescription = label,
                tint = if (primary) Color(0xFF04110E) else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(23.dp)
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun KeepAliveCard() {
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Brand.Warning.copy(alpha = 0.07f))
            .border(1.dp, Brand.Warning.copy(alpha = 0.20f), shape)
            .padding(horizontal = 13.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            Icons.Rounded.BatteryFull,
            contentDescription = null,
            tint = Brand.Warning,
            modifier = Modifier.size(17.dp)
        )
        Spacer(Modifier.width(10.dp))
        Text(
            "已在后台保活。若连接频繁中断，请在设置中允许自启动并关闭电池优化。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun HistoryRow(record: InstallRecord) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MonogramAvatar(record.label, 36.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(record.label, style = MaterialTheme.typography.titleSmall, maxLines = 1)
            Text(
                SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(record.timestamp)),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Box(
            Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(
                    if (record.success) Brand.Success.copy(alpha = 0.12f) else Brand.Danger.copy(alpha = 0.12f)
                )
                .padding(horizontal = 8.dp, vertical = 4.dp)
        ) {
            Text(
                if (record.success) "已安装" else "失败",
                style = MaterialTheme.typography.labelSmall,
                color = if (record.success) Brand.Success else Brand.Danger
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsSheet(vm: WatchViewModel, onDismiss: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val context = LocalContext.current

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = null
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp)
                .navigationBarsPadding()
        ) {
            Spacer(Modifier.height(18.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("设置", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                Box(
                    Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭", modifier = Modifier.size(17.dp))
                }
            }

            Spacer(Modifier.height(16.dp))
            Text(
                "外观",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ThemeMode.entries.forEach { mode ->
                    com.wearlink.assistant.ui.components.Pill(
                        text = when (mode) {
                            ThemeMode.DARK -> "深色"
                            ThemeMode.AMOLED -> "纯黑"
                            ThemeMode.LIGHT -> "浅色"
                        },
                        selected = state.themeMode == mode,
                        modifier = Modifier.weight(1f)
                    ) { vm.setTheme(mode) }
                }
            }

            Spacer(Modifier.height(18.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("端口变化自动找回", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "连接失败时自动重新发现端口，不用重新配对",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = state.autoConnect,
                    onCheckedChange = vm::setAutoConnect,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color(0xFF04110E),
                        checkedTrackColor = Brand.Mint
                    )
                )
            }

            Spacer(Modifier.height(18.dp))
            Text(
                "后台保活（ColorOS 建议全部设置）",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))

            SettingsAction("忽略电池优化") {
                runCatching {
                    context.startActivity(
                        Intent(
                            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            Uri.parse("package:${context.packageName}")
                        )
                    )
                }.onFailure { openAppDetails(context) }
            }
            SettingsAction("应用信息 / 权限") { openAppDetails(context) }
            SettingsAction("允许自启动（ColorOS）") {
                val intents = listOf(
                    Intent().setComponent(
                        ComponentName(
                            "com.coloros.safecenter",
                            "com.coloros.safecenter.permission.startup.FakeActivity"
                        )
                    ),
                    Intent().setComponent(
                        ComponentName(
                            "com.oplus.battery",
                            "com.oplus.powermanager.fuelgaue.PowerUsageModelActivity"
                        )
                    )
                )
                val launched = intents.any { intent ->
                    runCatching { context.startActivity(intent) }.isSuccess
                }
                if (!launched) openAppDetails(context)
            }
            Text(
                "提示：在最近任务中下拉本应用卡片可加锁，进一步降低被清理概率。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 6.dp)
            )

            Spacer(Modifier.height(18.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Rounded.Watch,
                    contentDescription = null,
                    tint = Brand.Mint,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(10.dp))
                Column {
                    Text("腕联 WatchLink", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "v1.0.0 · 适配 Android 14–17 / ColorOS 15–17",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            Text(
                "基于 ADB over TLS 直连手表，配对密钥使用 Android Keystore 加密保存，不上传任何数据。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}

private fun openAppDetails(context: android.content.Context) {
    runCatching {
        context.startActivity(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}

@Composable
private fun SettingsAction(label: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Icon(
            Icons.AutoMirrored.Rounded.ArrowForward,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(15.dp)
        )
    }
}
