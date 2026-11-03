package com.wearlink.assistant.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.automirrored.rounded.Help
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wearlink.assistant.WatchViewModel
import com.wearlink.assistant.core.NetDiag
import com.wearlink.assistant.data.ConnState
import com.wearlink.assistant.data.DiscoveredService
import com.wearlink.assistant.ui.components.GhostButton
import com.wearlink.assistant.ui.components.GradientButton
import com.wearlink.assistant.ui.components.LinkIllustration
import com.wearlink.assistant.ui.components.MonogramAvatar
import com.wearlink.assistant.ui.components.ScreenHeader
import com.wearlink.assistant.ui.components.SectionLabel
import com.wearlink.assistant.ui.components.StepIndicator
import com.wearlink.assistant.ui.components.SurfaceCard
import com.wearlink.assistant.ui.theme.Brand

@Composable
fun ConnectScreen(vm: WatchViewModel, onConnected: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    var showGuide by remember { mutableStateOf(false) }
    var manualInput by remember { mutableStateOf(false) }
    // 网卡列表会随热点开关变化，扫描状态一变就重新读一次
    val localSubnets = remember(state.discoveryOn, state.searching, state.discovered.size) {
        NetDiag.subnetSummary()
    }

    val step = when {
        state.isConnected || state.paired -> 2
        state.ip.isNotBlank() -> 1
        else -> 0
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
    ) {
        ScreenHeader(
            title = "连接手表",
            subtitle = "手机直连手表调试通道，全程不需要电脑",
            trailing = {
                StatusDot(state.conn)
            }
        )

        HeroBanner()

        Spacer(Modifier.height(16.dp))

        StepIndicator(
            steps = listOf("开启调试", "输入信息", "完成配对"),
            current = step,
            modifier = Modifier.padding(horizontal = 4.dp)
        )

        Spacer(Modifier.height(16.dp))

        SurfaceCard {
            // 放在最上面：首次配对和已配对都要能看到，否则错误提示会指向一个不存在的按钮
            if (!state.localNetGranted) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Brand.Warning.copy(alpha = 0.12f))
                        .border(1.dp, Brand.Warning.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                        .clickable { vm.requestLocalNetworkNow() }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Rounded.Wifi,
                        contentDescription = null,
                        tint = Brand.Warning,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "未授予「本地网络」权限，点这里授权",
                        style = MaterialTheme.typography.labelMedium,
                        color = Brand.Warning
                    )
                }
                Spacer(Modifier.height(12.dp))
            }

            if (!state.paired) {
                Text("首次配对", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    "手表「开发者选项 → 无线调试 → 使用配对码配对设备」里能看到下面三项",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(14.dp))

                WatchTextField(
                    value = state.ip,
                    onValueChange = vm::setIp,
                    label = "手表 IP 地址",
                    placeholder = "192.168.1.23",
                    keyboardType = KeyboardType.Text
                )

                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    WatchTextField(
                        value = state.pairPort,
                        onValueChange = vm::setPairPort,
                        label = "配对端口",
                        placeholder = "37851",
                        keyboardType = KeyboardType.Number,
                        modifier = Modifier.weight(0.85f)
                    )
                    WatchTextField(
                        value = state.code,
                        onValueChange = vm::setCode,
                        label = "配对码",
                        placeholder = "6 位数字",
                        keyboardType = KeyboardType.Number,
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "配对码只在「使用配对码配对设备」页面显示。只需配对一次，之后连接都不用再输。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(Modifier.height(16.dp))

                GradientButton(
                    text = "配对并连接",
                    modifier = Modifier.fillMaxWidth(),
                    icon = Icons.Rounded.Link,
                    loading = state.pairing || (state.connecting && state.searching),
                    enabled = state.ip.isNotBlank() && state.pairPort.isNotBlank() && state.code.length == 6,
                    onClick = vm::pair
                )
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(Brand.Success.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Rounded.Check,
                            contentDescription = null,
                            tint = Brand.Success,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("已配对 · 无需配对码", style = MaterialTheme.typography.titleMedium)
                        Text(
                            state.savedDevice?.displayName ?: "Galaxy Watch",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))
                Text(
                    "${state.ip.ifBlank { "—" }}:${state.connectPort.ifBlank { "—" }}",
                    style = MaterialTheme.typography.titleSmall,
                    color = Brand.Mint
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "打开应用不会自动连接——点下面按钮才会连。端口变了会自动找回，不用重新配对。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(Modifier.height(16.dp))

                GradientButton(
                    text = "连接手表",
                    modifier = Modifier.fillMaxWidth(),
                    icon = Icons.Rounded.Watch,
                    loading = state.connecting,
                    enabled = !state.connecting,
                    onClick = vm::connectSaved
                )

                if (state.searching) {
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(13.dp),
                            strokeWidth = 1.6.dp,
                            color = Brand.Mint
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "正在查找手表的新端口…",
                            style = MaterialTheme.typography.labelSmall,
                            color = Brand.Mint
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { vm.rescanAndConnect() }
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Rounded.Refresh,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "重新扫描连接",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { manualInput = !manualInput }
                        .padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        if (manualInput) "收起手动输入" else "手动指定 IP 与端口",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (manualInput) {
                    Spacer(Modifier.height(8.dp))
                    WatchTextField(
                        value = state.ip,
                        onValueChange = vm::setIp,
                        label = "手表 IP 地址",
                        placeholder = "192.168.1.23",
                        keyboardType = KeyboardType.Text
                    )
                    Spacer(Modifier.height(10.dp))
                    WatchTextField(
                        value = state.connectPort,
                        onValueChange = vm::setConnectPort,
                        label = "连接端口",
                        placeholder = "手表无线调试页显示的端口",
                        keyboardType = KeyboardType.Number
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "本机网段：$localSubnets",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(10.dp))
                    GhostButton("直接连接", Modifier.fillMaxWidth()) { vm.connect() }
                }

                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { vm.resetPairing() }
                        .padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "换一台手表 / 重新配对",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            val error = state.error
            if (error != null) {
                Spacer(Modifier.height(10.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Brand.Danger.copy(alpha = 0.10f))
                        .border(1.dp, Brand.Danger.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodySmall,
                        color = Brand.Danger
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        SurfaceCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Rounded.Wifi,
                        contentDescription = null,
                        tint = Brand.Mint,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("自动发现设备", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "打开后才扫描局域网，会请求「本地网络」权限",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = state.discoveryOn,
                    onCheckedChange = vm::toggleDiscovery,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color(0xFF04110E),
                        checkedTrackColor = Brand.Mint,
                        uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                )
            }

            if (state.discoveryOn) {
                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Spacer(Modifier.height(8.dp))
                if (state.discovered.isEmpty()) {
                    Column {
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(15.dp),
                                strokeWidth = 2.dp,
                                color = Brand.Mint
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                "正在扫描本机各网段…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            "逐台探测：$localSubnets",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "开热点也能搜到。若一直没有结果：确认手表「无线调试」已打开、" +
                                "手表已连上本机热点；也可以在上方手动填写 IP 和端口。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    state.discovered.forEach { service ->
                        DiscoveredRow(
                            service = service,
                            action = if (service.pairing) "填入" else "连接"
                        ) { vm.connectDiscovered(service) }
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        TutorialCard { showGuide = true }

        val saved = state.savedDevice
        if (saved != null && !state.isConnected) {
            SectionLabel("上次连接")
            SurfaceCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MonogramAvatar("W", 42.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(saved.displayName, style = MaterialTheme.typography.titleSmall)
                        Text(
                            "${saved.ip}:${saved.connectPort}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    GhostButton("连接", Modifier.width(78.dp)) { vm.connectSaved() }
                }
            }
        }

        Spacer(Modifier.height(24.dp))
    }

    if (showGuide) {
        PairingGuideSheet(onDismiss = { showGuide = false })
    }
}

@Composable
private fun StatusDot(conn: ConnState) {
    val color = when (conn) {
        ConnState.CONNECTED -> Brand.Success
        ConnState.CONNECTING, ConnState.RECONNECTING -> Brand.Warning
        ConnState.DISCONNECTED -> Brand.Danger
    }
    val label = when (conn) {
        ConnState.CONNECTED -> "已连接"
        ConnState.CONNECTING, ConnState.RECONNECTING -> "连接中"
        ConnState.DISCONNECTED -> "未连接"
    }
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(color.copy(alpha = 0.10f))
            .border(1.dp, color.copy(alpha = 0.35f), RoundedCornerShape(20.dp))
            .padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(6.dp).clip(RoundedCornerShape(3.dp)).background(color))
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = color)
    }
}

@Composable
private fun HeroBanner() {
    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF0C1A1B), Color(0xFF0D1622))
                )
            )
            .border(1.dp, Brand.Mint.copy(alpha = 0.16f), shape)
            .padding(top = 6.dp, bottom = 12.dp)
    ) {
        LinkIllustration(Modifier.fillMaxWidth())
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MiniTag("TLS 加密")
            Spacer(Modifier.width(6.dp))
            MiniTag("局域网直连")
            Spacer(Modifier.weight(1f))
            Text(
                "Watch6 · Wear OS",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun MiniTag(text: String) {
    Box(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Brand.Mint.copy(alpha = 0.10f))
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Text(text, style = MaterialTheme.typography.labelSmall, color = Brand.Mint)
    }
}

@Composable
private fun WatchTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String,
    keyboardType: KeyboardType,
    modifier: Modifier = Modifier.fillMaxWidth()
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        label = { Text(label, style = MaterialTheme.typography.labelMedium) },
        placeholder = { Text(placeholder, style = MaterialTheme.typography.bodyMedium) },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        textStyle = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = Brand.Mint,
            unfocusedBorderColor = MaterialTheme.colorScheme.outline,
            focusedLabelColor = Brand.Mint,
            unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
            cursorColor = Brand.Mint,
            focusedContainerColor = Color.Transparent,
            unfocusedContainerColor = Color.Transparent
        )
    )
}

@Composable
private fun DiscoveredRow(service: DiscoveredService, action: String, onUse: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onUse)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .clip(RoundedCornerShape(7.dp))
                .background(
                    if (service.pairing) Brand.Warning.copy(alpha = 0.14f) else Brand.Blue.copy(alpha = 0.14f)
                )
                .padding(horizontal = 7.dp, vertical = 3.dp)
        ) {
            Text(
                if (service.pairing) "配对" else "连接",
                style = MaterialTheme.typography.labelSmall,
                color = if (service.pairing) Brand.Warning else Brand.Blue
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                service.name,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
            Text(
                "${service.host}:${service.port}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            action,
            style = MaterialTheme.typography.labelMedium,
            color = Brand.Mint
        )
    }
}

@Composable
private fun TutorialCard(onClick: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.AutoMirrored.Rounded.Help, contentDescription = null, tint = Brand.Mint, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("不知道怎么开启无线调试？", style = MaterialTheme.typography.titleSmall)
            Text(
                "Galaxy Watch6 保姆级配对教程",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Icon(
            Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PairingGuideSheet(onDismiss: () -> Unit) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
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
                Text(
                    "开启手表无线调试",
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.weight(1f)
                )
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
            Spacer(Modifier.height(6.dp))
            Text(
                "以 Galaxy Watch6（Wear OS 5 / One UI Watch）为例",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(18.dp))

            GuideStep(1, "打开开发者模式", "手表「设置 → 关于手表 → 软件信息」，连续点击「版本号」7 次，直到提示已成为开发者。")
            GuideStep(2, "打开无线调试", "回到「设置 → 开发者选项」，开启「ADB 调试」，再开启「无线调试」，并保持手表亮屏。")
            GuideStep(3, "配对新设备", "进入「无线调试 → 使用配对码配对设备」，手表会显示 IP 地址、配对端口和 6 位配对码。")
            GuideStep(4, "在手机上配对", "把上述信息填入本页，点「开始配对」。手表弹出「允许调试」时勾选「始终允许」。")
            GuideStep(5, "连接端口", "回到「无线调试」主页面，将「IP 地址和端口」中的端口填入连接端口，点「连接手表」。")

            Spacer(Modifier.height(8.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Brand.Warning.copy(alpha = 0.08f))
                    .border(1.dp, Brand.Warning.copy(alpha = 0.25f), RoundedCornerShape(14.dp))
                    .padding(14.dp)
            ) {
                Column {
                    Text(
                        "常见问题",
                        style = MaterialTheme.typography.titleSmall,
                        color = Brand.Warning
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "· 手机需和手表连同一个 Wi-Fi，并暂时关闭 VPN\n" +
                            "· 公司或公共 Wi-Fi 可能有 AP 隔离，可改用手机热点\n" +
                            "· 手表息屏后 Wi-Fi 可能断开，连接期间建议保持亮屏或充电\n" +
                            "· 每次重新开关无线调试，端口都会变化，需要重新查看",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
            GradientButton("知道了", Modifier.fillMaxWidth()) { onDismiss() }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun GuideStep(index: Int, title: String, body: String) {
    Row(Modifier.padding(bottom = 16.dp)) {
        Box(
            Modifier
                .size(24.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(Brush.linearGradient(Brand.Gradient)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                "$index",
                style = MaterialTheme.typography.labelMedium,
                color = Color(0xFF04110E),
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(Modifier.width(12.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(3.dp))
            Text(
                body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
