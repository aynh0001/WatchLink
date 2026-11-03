package com.wearlink.assistant.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wearlink.assistant.WatchViewModel
import com.wearlink.assistant.data.InstallRecord
import com.wearlink.assistant.ui.components.GradientButton
import com.wearlink.assistant.ui.components.MonogramAvatar
import com.wearlink.assistant.ui.components.Pill
import com.wearlink.assistant.ui.components.ScreenHeader
import com.wearlink.assistant.ui.components.SectionLabel
import com.wearlink.assistant.ui.components.SurfaceCard
import com.wearlink.assistant.ui.components.dashedBorder
import com.wearlink.assistant.ui.theme.Brand
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class Resource(val title: String, val desc: String, val url: String, val tag: String)

private val resources = listOf(
    Resource("Wear OS 开源应用", "GitHub 上适配手表的开源 App 合集", "https://github.com/topics/wear-os", "应用"),
    Resource("Wear OS 表盘", "第三方表盘与表盘开发项目", "https://github.com/topics/watchface", "表盘"),
    Resource("APKMirror", "按应用名搜索，下载 arm 通用版 APK", "https://www.apkmirror.com/", "商店"),
    Resource("F-Droid", "开源应用仓库，部分支持 Wear OS", "https://f-droid.org/", "商店")
)

@Composable
fun LibraryScreen(vm: WatchViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    var tab by remember { mutableStateOf(0) }
    var query by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }

    val apkPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(vm::pickApk)
    }

    val filteredHistory = state.history.filter {
        query.isBlank() || it.label.contains(query, true) || it.packageName.contains(query, true)
    }
    val filteredResources = resources.filter {
        query.isBlank() || it.title.contains(query, true) || it.desc.contains(query, true) || it.tag.contains(query, true)
    }

    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 0.dp)
    ) {
        item {
            ScreenHeader("应用库", "本地 APK 或在线直链，一键装进手表")
        }
        item {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("搜索应用、表盘、工具", style = MaterialTheme.typography.bodyMedium) },
                leadingIcon = {
                    Icon(
                        Icons.Rounded.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                textStyle = MaterialTheme.typography.bodyMedium,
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
                Pill("本地安装", tab == 0) { tab = 0 }
                Pill("在线直链", tab == 1) { tab = 1 }
            }
        }

        if (tab == 0) {
            item {
                Spacer(Modifier.height(14.dp))
                PickApkCard { apkPicker.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream")) }
            }
            item {
                Text(
                    "安装前会校验是否为手表应用、最低系统版本是否兼容，通过后再推送到手表。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 10.dp, start = 4.dp)
                )
            }
            item { SectionLabel("安装记录") }
            if (filteredHistory.isEmpty()) {
                item {
                    SurfaceCard {
                        Text(
                            if (query.isBlank()) "还没有安装记录" else "没有匹配的记录",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                items(filteredHistory) { record ->
                    LibraryHistoryRow(record)
                    Spacer(Modifier.height(8.dp))
                }
            }
        } else {
            item {
                Spacer(Modifier.height(14.dp))
                SurfaceCard {
                    Text("通过下载直链安装", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "把 APK 的下载地址粘贴进来，手机下载后直接推送到手表",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = url,
                        onValueChange = { url = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("https://example.com/watch.apk") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        textStyle = MaterialTheme.typography.bodyMedium,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Brand.Mint,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outline,
                            cursorColor = Brand.Mint
                        )
                    )
                    Spacer(Modifier.height(12.dp))
                    GradientButton(
                        text = "下载并安装",
                        modifier = Modifier.fillMaxWidth(),
                        icon = Icons.Rounded.Download,
                        loading = state.downloading,
                        enabled = url.isNotBlank() && state.isConnected,
                        onClick = { vm.installFromUrl(url) }
                    )
                    if (!state.isConnected) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "请先在「连接」页连接手表",
                            style = MaterialTheme.typography.labelSmall,
                            color = Brand.Warning
                        )
                    }
                }
            }

            item { SectionLabel("资源导航") }
            items(filteredResources) { resource ->
                ResourceRow(resource)
                Spacer(Modifier.height(8.dp))
            }
        }

        item { Spacer(Modifier.height(26.dp)) }
    }
}

@Composable
private fun PickApkCard(onClick: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Brand.Mint.copy(alpha = 0.04f))
            .dashedBorder(Brand.Mint.copy(alpha = 0.38f), 20.dp)
            .clickable(onClick = onClick)
            .padding(vertical = 26.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(Brush.linearGradient(Brand.Gradient)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Rounded.Add,
                contentDescription = null,
                tint = Color(0xFF04110E),
                modifier = Modifier.size(26.dp)
            )
        }
        Spacer(Modifier.height(12.dp))
        Text("选择手机里的 APK", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(4.dp))
        Text(
            "支持 .apk 文件，安装包会先复制到本机缓存",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Rounded.FolderOpen,
                contentDescription = null,
                tint = Brand.Mint,
                modifier = Modifier.size(14.dp)
            )
            Spacer(Modifier.width(5.dp))
            Text(
                "浏览文件",
                style = MaterialTheme.typography.labelMedium,
                color = Brand.Mint,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun ResourceRow(resource: Resource) {
    val uriHandler = LocalUriHandler.current
    SurfaceCard(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { runCatching { uriHandler.openUri(resource.url) } }
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Rounded.Download,
                    contentDescription = null,
                    tint = Brand.Blue,
                    modifier = Modifier.size(18.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(resource.title, style = MaterialTheme.typography.titleSmall)
                Text(
                    resource.desc,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
            Box(
                Modifier
                    .clip(RoundedCornerShape(7.dp))
                    .background(Brand.Blue.copy(alpha = 0.12f))
                    .padding(horizontal = 7.dp, vertical = 3.dp)
            ) {
                Text(resource.tag, style = MaterialTheme.typography.labelSmall, color = Brand.Blue)
            }
        }
    }
}

@Composable
private fun LibraryHistoryRow(record: InstallRecord) {
    SurfaceCard(contentPadding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MonogramAvatar(record.label, 40.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(record.label, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                Text(
                    buildString {
                        append(record.packageName)
                        if (record.version.isNotBlank()) append(" · v${record.version.trimStart('v')}")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    if (record.success) "成功" else "失败",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (record.success) Brand.Success else Brand.Danger
                )
                Text(
                    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(record.timestamp)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
