package com.wearlink.assistant.data

import java.io.File

data class WatchDevice(
    val model: String,
    val ip: String,
    val connectPort: Int,
    val lastConnectedAt: Long = System.currentTimeMillis()
) {
    val displayName: String
        get() = model.ifBlank { "Galaxy Watch" }
}

data class DeviceInfo(
    val model: String = "",
    val manufacturer: String = "",
    val androidVersion: String = "",
    val sdk: Int = 0,
    val battery: Int = -1,
    val charging: Boolean = false,
    val storageTotal: Long = 0L,
    val storageFree: Long = 0L,
    val appCount: Int = 0,
    val uptime: String = ""
) {
    val storageUsed: Long get() = (storageTotal - storageFree).coerceAtLeast(0L)
    val storagePercent: Float
        get() = if (storageTotal <= 0) 0f else (storageUsed.toFloat() / storageTotal).coerceIn(0f, 1f)
}

data class InstalledApp(
    val packageName: String,
    val versionName: String,
    val versionCode: Long = 0L,
    val isSystem: Boolean = false,
    val label: String = "",
    val kind: AppKind = AppKind.APP,
    val enabled: Boolean = true
) {
    val displayLabel: String get() = label.ifBlank { AppLabels.humanize(packageName) }
}

enum class AppKind(val text: String) {
    APP("应用"),
    WATCHFACE("表盘"),
    SYSTEM("系统")
}

data class InstallRecord(
    val packageName: String,
    val label: String,
    val timestamp: Long,
    val success: Boolean,
    val version: String = ""
)

data class DiscoveredService(
    val name: String,
    val host: String,
    val port: Int,
    val pairing: Boolean
)

data class ApkMeta(
    val file: File,
    val packageName: String,
    val label: String,
    val versionName: String,
    val minSdk: Int,
    val sizeBytes: Long,
    val isWearApp: Boolean,
    val icon: android.graphics.Bitmap? = null
)

enum class ConnState { DISCONNECTED, CONNECTING, CONNECTED, RECONNECTING }

enum class LibraryTab { LOCAL, ONLINE }
