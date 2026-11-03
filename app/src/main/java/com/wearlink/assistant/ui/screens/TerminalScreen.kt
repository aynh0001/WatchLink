package com.wearlink.assistant.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wearlink.assistant.WatchViewModel
import com.wearlink.assistant.data.CommandGuard
import com.wearlink.assistant.data.TerminalEntry
import com.wearlink.assistant.ui.components.EmptyState
import com.wearlink.assistant.ui.components.GhostButton
import com.wearlink.assistant.ui.components.Pill
import com.wearlink.assistant.ui.components.ScreenHeader
import com.wearlink.assistant.ui.components.SurfaceCard
import com.wearlink.assistant.ui.theme.Brand

/** 界面里最多渲染的字符数，超出部分只保留在复制内容里，避免超长输出拖慢列表。 */
private const val MAX_RENDER_CHARS = 6000

private data class Preset(val label: String, val command: String)

private val PRESETS = listOf(
    Preset("型号", "getprop ro.product.model"),
    Preset("系统版本", "getprop ro.build.version.release"),
    Preset("电量", "dumpsys battery"),
    Preset("存储", "df -h /data"),
    Preset("用户应用", "pm list packages -3"),
    Preset("运行内存", "dumpsys meminfo | head -n 20"),
    Preset("屏幕分辨率", "wm size"),
    Preset("当前界面", "dumpsys window | grep -E 'mCurrentFocus|mFocusedApp'")
)

@Composable
fun TerminalScreen(vm: WatchViewModel, onGoConnect: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val context = LocalContext.current

    var historyCursor by remember { mutableIntStateOf(-1) }
    var risky by remember { mutableStateOf<Pair<String, CommandGuard.Risk>?>(null) }
    // 只有停在底部时才跟着新输出滚动，用户上滑翻看时不要把他拽回来
    var followOutput by remember { mutableStateOf(true) }

    val entries = state.terminal

    fun copyText(text: String) {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        manager.setPrimaryClip(ClipData.newPlainText("WatchLink", text))
        // Android 13 起系统自带「已复制」提示，不用再弹一次
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) vm.notify("已复制到剪贴板")
    }

    val submit: () -> Unit = {
        val command = state.terminalInput.trim()
        if (command.isEmpty()) {
            vm.notify("请输入要执行的命令")
        } else {
            val risk = CommandGuard.check(command)
            if (risk != null) {
                risky = command to risk
            } else {
                vm.runTerminal(command)
                historyCursor = -1
            }
        }
    }

    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (scrolling) followOutput = !listState.canScrollForward
        }
    }

    // 新命令出现时总是回到最新一条
    LaunchedEffect(entries.size) {
        if (entries.isNotEmpty()) {
            followOutput = true
            listState.scrollToItem(entries.lastIndex)
        }
    }

    // 运行中的输出增长时跟着滚
    val lastLength = entries.lastOrNull()?.let { it.stdout.length + it.stderr.length } ?: 0
    LaunchedEffect(lastLength) {
        if (followOutput && entries.isNotEmpty()) listState.scrollToItem(entries.lastIndex)
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        ScreenHeader(
            title = "终端",
            subtitle = when {
                !state.isConnected -> "连接手表后可直接执行 shell 命令"
                state.terminalRunning -> "正在执行，输出实时显示"
                else -> "${state.device?.displayName ?: "手表"} · 以 shell 身份执行"
            },
            trailing = {
                if (entries.isNotEmpty()) {
                    Box(
                        Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                            .clickable { vm.clearTerminal() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Rounded.DeleteSweep,
                            contentDescription = "清空记录",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        )

        if (!state.isConnected) {
            EmptyState(
                icon = Icons.Rounded.Terminal,
                title = "还没有连接手表",
                description = "终端里的命令会直接发送到手表执行，先连接再回来。",
                modifier = Modifier.weight(1f),
                action = { GhostButton("去连接手表", onClick = onGoConnect) }
            )
            return@Column
        }

        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(PRESETS) { preset ->
                Pill(text = preset.label, selected = false) {
                    vm.useTerminalCommand(preset.command)
                    historyCursor = -1
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        if (entries.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        Icons.Rounded.Terminal,
                        contentDescription = null,
                        tint = Brand.Mint.copy(alpha = 0.7f),
                        modifier = Modifier.size(38.dp)
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "输入命令开始",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "例如 pm list packages -3\n点上方标签可快速填入常用命令",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(14.dp))
                    Text(
                        "单条命令最长执行 60 秒，输出超过 32K 字符会自动截断",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 12.dp)
            ) {
                items(entries, key = { it.id }) { entry ->
                    TerminalCard(
                        entry = entry,
                        onCopy = { copyText(entry.clipboardText()) },
                        onRerun = { vm.runTerminal(entry.command) }
                    )
                }
            }
        }

        InputBar(
            value = state.terminalInput,
            running = state.terminalRunning,
            enabled = state.isConnected,
            onValueChange = {
                historyCursor = -1
                vm.setTerminalInput(it)
            },
            onSubmit = submit,
            onStop = vm::abortTerminal,
            onHistory = {
                val list = state.terminalHistory
                if (list.isEmpty()) {
                    vm.notify("还没有执行记录")
                } else {
                    val next = (historyCursor + 1).coerceAtMost(list.lastIndex)
                    historyCursor = next
                    vm.useTerminalCommand(list[next])
                }
            }
        )
    }

    val pending = risky
    if (pending != null) {
        RiskDialog(
            command = pending.first,
            risk = pending.second,
            onConfirm = {
                risky = null
                vm.runTerminal(pending.first)
                historyCursor = -1
            },
            onDismiss = { risky = null }
        )
    }
}

private fun TerminalEntry.clipboardText(): String = buildString {
    append("$ ").append(command)
    if (stdout.isNotBlank()) {
        append('\n')
        append(stdout.trimEnd())
    }
    if (stderr.isNotBlank()) {
        append('\n')
        append(stderr.trimEnd())
    }
    if (error != null) {
        append('\n')
        append(error)
    }
}

@Composable
private fun InputBar(
    value: String,
    running: Boolean,
    enabled: Boolean,
    onValueChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onStop: () -> Unit,
    onHistory: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .clickable(onClick = onHistory),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Rounded.History,
                contentDescription = "上一条命令",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(19.dp)
            )
        }
        Spacer(Modifier.width(8.dp))
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.weight(1f),
            enabled = !running,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium.copy(
                fontFamily = FontFamily.Monospace,
                fontSize = 12.5.sp
            ),
            placeholder = {
                Text(
                    "输入 shell 命令",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Ascii,
                imeAction = ImeAction.Send
            ),
            keyboardActions = KeyboardActions(onSend = { onSubmit() }),
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Brand.Mint.copy(alpha = 0.7f),
                unfocusedBorderColor = MaterialTheme.colorScheme.outline
            )
        )
        Spacer(Modifier.width(8.dp))
        Box(
            Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(
                    when {
                        running -> Brush.linearGradient(listOf(Brand.Danger, Brand.Danger))
                        !enabled || value.isBlank() -> Brush.linearGradient(
                            listOf(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.colorScheme.surfaceContainerHigh)
                        )
                        else -> Brush.linearGradient(Brand.Gradient)
                    }
                )
                .clickable {
                    if (running) onStop() else onSubmit()
                },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (running) Icons.Rounded.Stop else Icons.AutoMirrored.Rounded.Send,
                contentDescription = if (running) "停止" else "执行",
                tint = if (running) Color.White
                else if (!enabled || value.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant
                else Color(0xFF04110E),
                modifier = Modifier.size(19.dp)
            )
        }
    }
}

@Composable
private fun TerminalCard(entry: TerminalEntry, onCopy: () -> Unit, onRerun: () -> Unit) {
    SurfaceCard(contentPadding = 0.dp) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Text(
                    "❯",
                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    color = Brand.Mint
                )
                Spacer(Modifier.width(8.dp))
                SelectionContainer(Modifier.weight(1f)) {
                    Text(
                        entry.command,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.5.sp
                        ),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Spacer(Modifier.width(8.dp))
                StatusBadge(entry)
            }

            if (entry.running) {
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(3.dp).clip(CircleShape),
                    color = Brand.Mint,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
            }

            val stdout = entry.stdout.trimEnd()
            if (stdout.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                OutputBlock(
                    text = stdout,
                    color = MaterialTheme.colorScheme.onSurface,
                    background = MaterialTheme.colorScheme.surfaceVariant
                )
            }

            val stderr = entry.stderr.trimEnd()
            if (stderr.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                OutputBlock(
                    text = stderr,
                    color = MaterialTheme.colorScheme.error,
                    background = MaterialTheme.colorScheme.error.copy(alpha = 0.08f)
                )
            }

            if (stdout.isBlank() && stderr.isBlank() && !entry.running && entry.error == null) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "命令执行完成，没有输出",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (entry.error != null) {
                Spacer(Modifier.height(8.dp))
                Text(
                    entry.error,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (entry.aborted) MaterialTheme.colorScheme.onSurfaceVariant else Brand.Danger
                )
            }

            if (!entry.running) {
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (entry.durationMs > 0) {
                        Text(
                            "耗时 ${entry.durationMs} ms",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (entry.truncated) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "输出过长已截断",
                            style = MaterialTheme.typography.labelSmall,
                            color = Brand.Warning
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    SmallAction(Icons.Rounded.ContentCopy, "复制", onCopy)
                    Spacer(Modifier.width(6.dp))
                    SmallAction(Icons.Rounded.Refresh, "再执行", onRerun)
                }
            }
        }
    }
}

@Composable
private fun OutputBlock(text: String, color: Color, background: Color) {
    val shown = if (text.length > MAX_RENDER_CHARS) text.take(MAX_RENDER_CHARS) else text
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(background)
            .padding(10.dp)
    ) {
        Column {
            SelectionContainer {
                Text(
                    shown,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.5.sp,
                        lineHeight = 17.sp
                    ),
                    color = color
                )
            }
            if (text.length > MAX_RENDER_CHARS) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "… 还有 ${text.length - MAX_RENDER_CHARS} 个字符未显示，复制可拿到完整输出",
                    style = MaterialTheme.typography.labelSmall,
                    color = color.copy(alpha = 0.75f)
                )
            }
        }
    }
}

@Composable
private fun StatusBadge(entry: TerminalEntry) {
    val (text, color) = when {
        entry.running -> "运行中" to Brand.Mint
        entry.aborted -> "已停止" to MaterialTheme.colorScheme.onSurfaceVariant
        entry.truncated -> "已截断" to Brand.Warning
        entry.error != null -> "失败" to Brand.Danger
        entry.exitCode == 0 -> "成功" to Brand.Success
        entry.exitCode != null -> "退出码 ${entry.exitCode}" to Brand.Warning
        else -> "已结束" to Brand.Warning
    }
    Box(
        Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(color.copy(alpha = 0.13f))
            .padding(horizontal = 7.dp, vertical = 2.dp)
    ) {
        Text(text, style = MaterialTheme.typography.labelSmall, color = color)
    }
}

@Composable
private fun SmallAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            icon,
            contentDescription = label,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(13.dp)
        )
        Spacer(Modifier.width(4.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun RiskDialog(
    command: String,
    risk: CommandGuard.Risk,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(24.dp),
        title = { Text("这条命令有风险", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column {
                Text(
                    risk.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = Brand.Danger
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    risk.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(10.dp)
                ) {
                    SelectionContainer {
                        Text(
                            command,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.5.sp
                            ),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "命令会立刻在手表上执行，继续前请确认参数无误。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text("仍要执行", color = Brand.Danger)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    )
}
