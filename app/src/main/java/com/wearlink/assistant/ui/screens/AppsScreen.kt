package com.wearlink.assistant.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wearlink.assistant.WatchViewModel
import com.wearlink.assistant.data.AppKind
import com.wearlink.assistant.data.InstalledApp
import com.wearlink.assistant.ui.components.MonogramAvatar
import com.wearlink.assistant.ui.components.Pill
import com.wearlink.assistant.ui.components.ScreenHeader
import com.wearlink.assistant.ui.components.SurfaceCard
import com.wearlink.assistant.ui.theme.Brand

private enum class AppAction(val title: String, val desc: String) {
    UNINSTALL("卸载应用", "从手表移除该应用，数据一并删除"),
    CLEAR_DATA("清除数据", "保留应用，重置为首次安装状态"),
    FORCE_STOP("强制停止", "立即结束该应用的后台进程"),
    BACKUP("备份 APK", "把安装包导出到手机保存"),
    ENABLE("启用应用", "恢复应用，重新出现在手表应用列表"),
    DISABLE("停用应用", "对当前用户隐藏应用，数据保留")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppsScreen(vm: WatchViewModel, onGoConnect: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    var filter by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<InstalledApp?>(null) }
    var pendingAction by remember { mutableStateOf<Pair<AppAction, InstalledApp>?>(null) }

    val filtered = state.apps.filter { app ->
        val matchesFilter = when (filter) {
            1 -> !app.isSystem
            2 -> app.isSystem
            else -> true
        }
        val matchesQuery = query.isBlank() ||
            app.displayLabel.contains(query, true) ||
            app.packageName.contains(query, true)
        matchesFilter && matchesQuery
    }
    val userCount = state.apps.count { !it.isSystem }
    val systemCount = state.apps.count { it.isSystem }

    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 20.dp)
    ) {
        item {
            ScreenHeader(
                title = "应用管理",
                subtitle = if (state.isConnected) "共 ${state.apps.size} 个应用" else "连接后可管理手表应用",
                trailing = {
                    Box(
                        Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .border(
                                1.dp,
                                MaterialTheme.colorScheme.outlineVariant,
                                RoundedCornerShape(12.dp)
                            )
                            .clickable { vm.loadApps() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Rounded.Refresh,
                            contentDescription = "刷新",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            )
        }

        if (!state.isConnected) {
            item {
                SurfaceCard {
                    Column(
                        Modifier.fillMaxWidth().padding(vertical = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            Icons.Rounded.Apps,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(30.dp)
                        )
                        Spacer(Modifier.height(10.dp))
                        Text("手表未连接", style = MaterialTheme.typography.titleSmall)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "连接手表后可以查看、卸载与停用应用",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(12.dp))
                        com.wearlink.assistant.ui.components.GhostButton("去连接", Modifier.width(120.dp)) {
                            onGoConnect()
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
            return@LazyColumn
        }

        item {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("搜索应用名或包名", style = MaterialTheme.typography.bodyMedium) },
                leadingIcon = {
                    Icon(
                        Icons.Rounded.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                },
                trailingIcon = if (query.isBlank()) null else {
                    {
                        Icon(
                            Icons.Rounded.Close,
                            contentDescription = "清空",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(17.dp).clickable { query = "" }
                        )
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                textStyle = MaterialTheme.typography.bodyMedium,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Brand.Mint.copy(alpha = 0.6f),
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                    focusedContainerColor = MaterialTheme.colorScheme.surface,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                    cursorColor = Brand.Mint
                )
            )
        }

        item {
            Row(
                Modifier.padding(top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Pill("全部 ${state.apps.size}", filter == 0) { filter = 0 }
                Pill("用户应用 $userCount", filter == 1) { filter = 1 }
                Pill("系统应用 $systemCount", filter == 2) { filter = 2 }
            }
        }

        if (state.appsLoading && state.apps.isEmpty()) {
            item {
                Column(
                    Modifier.fillMaxWidth().padding(vertical = 40.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        strokeWidth = 2.dp,
                        color = Brand.Mint
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "正在读取手表应用列表…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        state.appsError?.let { error ->
            item {
                Spacer(Modifier.height(14.dp))
                SurfaceCard(borderColor = Brand.Danger.copy(alpha = 0.3f)) {
                    Text(error, style = MaterialTheme.typography.bodySmall, color = Brand.Danger)
                }
            }
        }

        if (!state.appsLoading && filtered.isEmpty() && state.apps.isNotEmpty()) {
            item {
                Text(
                    "没有匹配的应用",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 30.dp)
                )
            }
        }

        items(filtered, key = { it.packageName }) { app ->
            AppRow(app) { selected = app }
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                modifier = Modifier.padding(start = 56.dp)
            )
        }

        item { Spacer(Modifier.height(26.dp)) }
    }

    val current = selected
    if (current != null) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { selected = null },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surface,
            dragHandle = null
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp)
                    .navigationBarsPadding()
            ) {
                Spacer(Modifier.height(18.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MonogramAvatar(current.displayLabel, 44.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(current.displayLabel, style = MaterialTheme.typography.titleMedium)
                        Text(
                            current.packageName,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Spacer(Modifier.height(6.dp))

                AppAction.entries.filter { action ->
                    when (action) {
                        AppAction.ENABLE -> !current.enabled
                        AppAction.DISABLE -> current.enabled
                        else -> true
                    }
                }.forEach { action ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                pendingAction = action to current
                                selected = null
                            }
                            .padding(vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = when (action) {
                                AppAction.UNINSTALL -> Icons.Rounded.Delete
                                AppAction.CLEAR_DATA -> Icons.Rounded.CleaningServices
                                AppAction.FORCE_STOP -> Icons.Rounded.PowerSettingsNew
                                AppAction.BACKUP -> Icons.Rounded.SaveAlt
                                AppAction.ENABLE -> Icons.Rounded.PlayArrow
                                AppAction.DISABLE -> Icons.Rounded.Block
                            },
                            contentDescription = null,
                            tint = if (action == AppAction.UNINSTALL) Brand.Danger else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(14.dp))
                        Column {
                            Text(
                                action.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = if (action == AppAction.UNINSTALL) Brand.Danger else MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                action.desc,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    val action = pendingAction
    if (action != null) {
        val (type, app) = action
        AlertDialog(
            onDismissRequest = { pendingAction = null },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text(type.title, style = MaterialTheme.typography.titleLarge) },
            text = {
                Column {
                    Text(
                        "确定要对「${app.displayLabel}」执行此操作吗？",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (app.isSystem) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "这是系统应用，卸载或停用可能导致手表功能异常，请确认后再继续。",
                            style = MaterialTheme.typography.labelSmall,
                            color = Brand.Warning
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    when (type) {
                        AppAction.UNINSTALL -> vm.uninstall(app)
                        AppAction.CLEAR_DATA -> vm.clearData(app)
                        AppAction.FORCE_STOP -> vm.forceStop(app)
                        AppAction.BACKUP -> vm.backupApk(app)
                        AppAction.ENABLE -> vm.setEnabled(app, true)
                        AppAction.DISABLE -> vm.setEnabled(app, false)
                    }
                    pendingAction = null
                }) {
                    Text("确定", color = if (type == AppAction.UNINSTALL) Brand.Danger else Brand.Mint)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingAction = null }) {
                    Text("取消", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        )
    }
}

@Composable
private fun AppRow(app: InstalledApp, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MonogramAvatar(app.displayLabel, 42.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                app.displayLabel,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1
            )
            Spacer(Modifier.height(2.dp))
            Text(
                buildString {
                    append(app.packageName)
                    if (app.versionName.isNotBlank()) append(" · ${app.versionName}")
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
        Spacer(Modifier.width(8.dp))
        Tag(
            text = when {
                !app.enabled -> "已停用"
                app.isSystem -> "系统"
                app.kind == AppKind.WATCHFACE -> "表盘"
                else -> "用户"
            },
            color = when {
                !app.enabled -> Brand.Warning
                app.isSystem -> MaterialTheme.colorScheme.onSurfaceVariant
                app.kind == AppKind.WATCHFACE -> Brand.Blue
                else -> Brand.Mint
            }
        )
        Spacer(Modifier.width(6.dp))
        Icon(
            Icons.Rounded.MoreVert,
            contentDescription = "操作",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp).clickable(onClick = onClick)
        )
    }
}

@Composable
private fun Tag(text: String, color: Color) {
    Box(
        Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(text, style = MaterialTheme.typography.labelSmall, color = color, fontWeight = FontWeight.Medium)
    }
}
