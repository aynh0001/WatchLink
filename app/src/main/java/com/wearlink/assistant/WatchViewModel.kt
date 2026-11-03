package com.wearlink.assistant

import android.app.Application
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.wearlink.assistant.core.AdbRepository
import com.wearlink.assistant.data.ApkMeta
import com.wearlink.assistant.data.ConnState
import com.wearlink.assistant.data.DeviceInfo
import com.wearlink.assistant.data.DiscoveredService
import com.wearlink.assistant.data.InstallRecord
import com.wearlink.assistant.data.InstalledApp
import com.wearlink.assistant.data.ShellInput
import com.wearlink.assistant.data.ShellInputResult
import com.wearlink.assistant.data.TerminalEntry
import com.wearlink.assistant.data.WatchDevice
import com.wearlink.assistant.ui.theme.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

data class WatchUiState(
    val conn: ConnState = ConnState.DISCONNECTED,
    val device: WatchDevice? = null,
    val savedDevice: WatchDevice? = null,
    val info: DeviceInfo? = null,
    val infoLoading: Boolean = false,

    val ip: String = "",
    val pairPort: String = "",
    val code: String = "",
    val connectPort: String = "",
    val pairing: Boolean = false,
    val connecting: Boolean = false,
    val paired: Boolean = false,
    val error: String? = null,

    val discoveryOn: Boolean = false,
    val discovering: Boolean = false,
    val discovered: List<DiscoveredService> = emptyList(),

    val apps: List<InstalledApp> = emptyList(),
    val appsLoading: Boolean = false,
    val appsError: String? = null,

    val pendingApk: ApkMeta? = null,
    val parsingApk: Boolean = false,
    val downloading: Boolean = false,
    val installProgress: Float? = null,
    val installLabel: String = "",
    val installing: Boolean = false,

    val history: List<InstallRecord> = emptyList(),

    val terminal: List<TerminalEntry> = emptyList(),
    val terminalInput: String = "",
    val terminalRunning: Boolean = false,
    val terminalHistory: List<String> = emptyList(),

    val themeMode: ThemeMode = ThemeMode.DARK,
    val autoConnect: Boolean = true,
    val busy: String? = null,
    val logs: List<String> = emptyList()
) {
    val isConnected: Boolean get() = conn == ConnState.CONNECTED
}

class WatchViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as WatchApp
    private val repo: AdbRepository = app.repo
    private val prefs = app.prefs

    private val _state = MutableStateFlow(
        WatchUiState(
            savedDevice = prefs.device,
            ip = prefs.lastIp,
            pairPort = prefs.lastPairPort,
            code = prefs.lastCode,
            connectPort = prefs.lastConnectPort,
            history = prefs.history,
            terminalHistory = prefs.terminalHistory,
            themeMode = prefs.themeMode,
            autoConnect = prefs.autoConnect,
            device = repo.currentDevice,
            conn = repo.state.value
        )
    )
    val state: StateFlow<WatchUiState> = _state.asStateFlow()

    private val _events = Channel<String>(Channel.BUFFERED)

    /** 用户主动断开后，心跳不应再把连接自动拉起来。 */
    @Volatile
    private var manualDisconnect = false
    val events = _events.receiveAsFlow()

    init {
        viewModelScope.launch {
            repo.state.collect { conn -> _state.update { it.copy(conn = conn) } }
        }
        viewModelScope.launch { heartbeat() }
        viewModelScope.launch {
            repo.device.collect { device -> _state.update { it.copy(device = device) } }
        }
        viewModelScope.launch {
            app.discovery.services.collect { list -> onDiscovered(list) }
        }

        // 自动重连上次设备
        val saved = prefs.device
        if (saved != null && prefs.autoConnect) {
            viewModelScope.launch {
                _state.update { it.copy(connecting = true) }
                val result = repo.connect(saved.ip, saved.connectPort)
                _state.update { it.copy(connecting = false) }
                result.onSuccess { device ->
                    manualDisconnect = false
                    _state.update { s -> s.copy(device = device, paired = true, savedDevice = device) }
                    prefs.device = device
                    loadInfo(silent = true)
                    loadApps()
                }.onFailure { error ->
                    log("自动重连失败：${error.message}（手表端口可能已变化）")
                }
            }
        }
    }

    // ------------------------------------------------------------- 表单输入

    fun setIp(value: String) {
        _state.update { it.copy(ip = value.filter { ch -> ch.isDigit() || ch == '.' }, error = null) }
    }

    fun setPairPort(value: String) {
        _state.update { it.copy(pairPort = value.filter { ch -> ch.isDigit() }.take(5), error = null) }
    }

    fun setCode(value: String) {
        _state.update { it.copy(code = value.filter { ch -> ch.isDigit() }.take(6), error = null) }
    }

    fun setConnectPort(value: String) {
        _state.update { it.copy(connectPort = value.filter { ch -> ch.isDigit() }.take(5), error = null) }
    }

    fun clearError() = _state.update { it.copy(error = null) }

    private fun onDiscovered(list: List<DiscoveredService>) {
        _state.update { current ->
            val pairingService = list.firstOrNull { it.pairing }
            val connectService = list.firstOrNull { !it.pairing }
            val anyHost = (pairingService ?: connectService)?.host
            current.copy(
                discovered = list,
                ip = if (current.ip.isBlank() && anyHost != null) anyHost else current.ip,
                pairPort = if (current.pairPort.isBlank() && pairingService != null) pairingService.port.toString() else current.pairPort,
                connectPort = if (current.connectPort.isBlank() && connectService != null) connectService.port.toString() else current.connectPort
            )
        }
    }

    fun useService(service: DiscoveredService) {
        _state.update {
            if (service.pairing) {
                it.copy(ip = service.host, pairPort = service.port.toString(), error = null)
            } else {
                it.copy(ip = service.host, connectPort = service.port.toString(), error = null)
            }
        }
    }

    fun toggleDiscovery(enabled: Boolean) {
        _state.update { it.copy(discoveryOn = enabled, discovering = enabled) }
        if (enabled) {
            app.discovery.start()
            log("开始局域网发现")
        } else {
            app.discovery.stop()
            _state.update { it.copy(discovered = emptyList()) }
        }
    }

    // ------------------------------------------------------------- 配对 / 连接

    fun pair() {
        val current = _state.value
        val port = current.pairPort.toIntOrNull()
        if (current.ip.isBlank()) {
            _state.update { it.copy(error = "请先填写手表的 IP 地址") }
            return
        }
        if (port == null) {
            _state.update { it.copy(error = "请填写手表显示的配对端口") }
            return
        }
        if (current.code.length != 6) {
            _state.update { it.copy(error = "请输入手表上显示的 6 位配对码") }
            return
        }

        viewModelScope.launch {
            _state.update { it.copy(pairing = true, error = null) }
            val result = repo.pair(current.ip, port, current.code)
            _state.update { it.copy(pairing = false) }
            result.onSuccess {
                prefs.lastIp = current.ip
                prefs.lastPairPort = current.pairPort
                prefs.lastCode = ""
                _state.update { it.copy(paired = true, error = null) }
                emit("配对成功，请点击「连接手表」")
                log("配对成功 ${current.ip}:$port")
                // 配对成功后通常已能拿到连接端口，尝试自动填充
                val connect = app.discovery.services.value.firstOrNull { !it.pairing }
                if (connect != null) {
                    _state.update { it.copy(connectPort = connect.port.toString()) }
                }
            }.onFailure { error ->
                _state.update { it.copy(error = error.message ?: "配对失败") }
                log("配对失败：${error.message}")
            }
        }
    }

    fun connect() {
        val current = _state.value
        val port = current.connectPort.toIntOrNull()
            ?: current.discovered.firstOrNull { !it.pairing }?.port
        if (current.ip.isBlank()) {
            _state.update { it.copy(error = "请先填写手表的 IP 地址") }
            return
        }
        if (port == null) {
            _state.update { it.copy(error = "请填写连接端口（手表无线调试主界面上的端口）") }
            return
        }

        viewModelScope.launch {
            _state.update { it.copy(connecting = true, error = null) }
            val result = repo.connect(current.ip, port)
            _state.update { it.copy(connecting = false) }
            result.onSuccess { device ->
                manualDisconnect = false
                prefs.lastConnectPort = port.toString()
                prefs.device = device
                _state.update { it.copy(paired = true, savedDevice = device, error = null) }
                emit("已连接 ${device.displayName}")
                log("已连接 ${device.ip}:$port")
                loadInfo()
                loadApps()
            }.onFailure { error ->
                _state.update { it.copy(error = error.message ?: "连接失败") }
                log("连接失败：${error.message}")
            }
        }
    }

    fun connectSaved() {
        val saved = _state.value.savedDevice ?: prefs.device ?: return
        _state.update { it.copy(ip = saved.ip, connectPort = saved.connectPort.toString()) }
        viewModelScope.launch {
            _state.update { it.copy(connecting = true, error = null) }
            val result = repo.connect(saved.ip, saved.connectPort)
            _state.update { it.copy(connecting = false) }
            result.onSuccess {
                manualDisconnect = false
                prefs.device = it
                _state.update { s -> s.copy(savedDevice = it, paired = true) }
                emit("已重新连接 ${it.displayName}")
                loadInfo()
                loadApps()
            }.onFailure { error ->
                _state.update { it.copy(error = error.message ?: "连接失败") }
            }
        }
    }

    fun resetPairing() {
        _state.update { it.copy(paired = false, connectPort = "", error = null) }
    }

    fun disconnect() {
        manualDisconnect = true
        repo.abortShell()
        repo.disconnect()
        _state.update { it.copy(pairing = false, connecting = false, apps = emptyList(), info = null) }
        emit("已断开连接")
    }

    fun forgetDevice() {
        manualDisconnect = true
        repo.abortShell()
        repo.disconnect()
        prefs.device = null
        _state.update {
            it.copy(savedDevice = null, device = null, paired = false, info = null, apps = emptyList())
        }
        emit("已移除配对记录")
    }

    // ------------------------------------------------------------- 设备信息 / 应用

    fun loadInfo(silent: Boolean = false) {
        if (!repo.isConnected) return
        viewModelScope.launch {
            if (!silent) _state.update { it.copy(infoLoading = true) }
            val result = repo.fetchInfo()
            result.onSuccess { info -> _state.update { it.copy(info = info, infoLoading = false) } }
                .onFailure { error ->
                    _state.update { it.copy(infoLoading = false) }
                    if (!silent) emit(error.message ?: "读取设备信息失败")
                }
        }
    }

    fun loadApps() {
        if (!repo.isConnected) return
        viewModelScope.launch {
            _state.update { it.copy(appsLoading = true, appsError = null) }
            val result = repo.listApps()
            result.onSuccess { apps ->
                _state.update { it.copy(apps = apps, appsLoading = false) }
            }.onFailure { error ->
                _state.update { it.copy(appsLoading = false, appsError = error.message ?: "读取应用列表失败") }
            }
        }
    }

    fun refreshAll() {
        loadInfo()
        loadApps()
    }

    // ------------------------------------------------------------- 安装

    fun pickApk(uri: Uri) {
        viewModelScope.launch {
            _state.update { it.copy(parsingApk = true, installProgress = null) }
            val result = withContext(Dispatchers.IO) { runCatching { copyToCache(uri) } }
            val meta = result.getOrNull()?.let { file ->
                withContext(Dispatchers.IO) { runCatching { parseApk(file) }.getOrNull() }
            }
            _state.update { it.copy(parsingApk = false) }
            when {
                result.isFailure -> emit(result.exceptionOrNull()?.message ?: "读取文件失败")
                meta == null -> emit("无法解析该 APK，请确认文件完整")
                else -> queueApk(meta)
            }
        }
    }

    fun dismissApk() = _state.update { it.copy(pendingApk = null) }

    /** 统一入口：校验连接与最低 SDK 后再进入安装确认。 */
    private fun queueApk(meta: ApkMeta) {
        if (!repo.isConnected) {
            _state.update { it.copy(error = "请先连接手表，再安装 ${meta.label}") }
            emit("尚未连接手表")
            return
        }
        val watchSdk = _state.value.info?.sdk ?: 0
        if (watchSdk > 0 && meta.minSdk > watchSdk) {
            _state.update {
                it.copy(error = "该应用要求 Android API ${meta.minSdk}，高于手表的 API $watchSdk")
            }
            emit("版本不兼容，已阻止安装")
            return
        }
        _state.update { it.copy(pendingApk = meta, error = null) }
    }

    fun confirmInstall() {
        val meta = _state.value.pendingApk ?: return
        viewModelScope.launch {
            _state.update {
                it.copy(pendingApk = null, installing = true, installProgress = 0f, installLabel = meta.label)
            }
            val result = repo.install(meta.file) { progress ->
                _state.update { it.copy(installProgress = progress) }
            }
            _state.update { it.copy(installing = false, installProgress = null) }

            val record = InstallRecord(
                packageName = meta.packageName,
                label = meta.label,
                timestamp = System.currentTimeMillis(),
                success = result.isSuccess,
                version = meta.versionName
            )
            prefs.addHistory(record)
            _state.update { it.copy(pendingApk = null, history = prefs.history) }

            result.onSuccess {
                emit("${meta.label} 安装成功")
                log("安装成功 ${meta.packageName}")
                loadInfo(silent = true)
                loadApps()
            }.onFailure { error ->
                emit(error.message ?: "安装失败")
                log("安装失败 ${meta.packageName}：${error.message}")
            }
        }
    }

    fun installFromUrl(url: String) {
        val trimmed = url.trim()
        if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) {
            emit("请输入以 http(s):// 开头的 APK 下载地址")
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(downloading = true, installProgress = 0f, installLabel = "正在下载") }
            val result = withContext(Dispatchers.IO) { runCatching { download(trimmed) } }
            _state.update { it.copy(downloading = false, installProgress = null) }
            result.onSuccess { file ->
                val meta = withContext(Dispatchers.IO) { runCatching { parseApk(file) }.getOrNull() }
                if (meta == null) {
                    emit("下载完成，但不是有效的 APK")
                } else {
                    queueApk(meta)
                }
            }.onFailure { error ->
                emit(error.message ?: "下载失败")
            }
        }
    }

    private fun copyToCache(uri: Uri): File {
        val resolver = getApplication<Application>().contentResolver
        val name = resolver.query(uri, null, null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
        } ?: "picked.apk"
        val file = File(getApplication<Application>().cacheDir, name.substringAfterLast('/'))
        resolver.openInputStream(uri)?.use { input ->
            file.outputStream().use { output -> input.copyTo(output) }
        } ?: throw IOException("无法读取所选文件")
        if (!file.name.endsWith(".apk", true)) throw IOException("请选择 .apk 文件")
        return file
    }

    private fun parseApk(file: File): ApkMeta? {
        val pm = getApplication<Application>().packageManager
        val info = pm.getPackageArchiveInfo(file.absolutePath, 0) ?: return null
        val appInfo = info.applicationInfo ?: return null
        appInfo.sourceDir = file.absolutePath
        appInfo.publicSourceDir = file.absolutePath
        val label = runCatching { pm.getApplicationLabel(appInfo).toString() }.getOrDefault(file.name)
        val icon: Bitmap? = runCatching { appInfo.loadIcon(pm).toBitmap(144, 144) }.getOrNull()
        val hasWatchFeature = info.reqFeatures?.any { it.name == "android.hardware.type.watch" } == true
        return ApkMeta(
            file = file,
            packageName = info.packageName,
            label = label,
            versionName = info.versionName ?: "",
            minSdk = appInfo.minSdkVersion,
            sizeBytes = file.length(),
            isWearApp = hasWatchFeature,
            icon = icon
        )
    }

    private suspend fun download(url: String): File {
        val target = File(getApplication<Application>().cacheDir, "download_${System.currentTimeMillis()}.apk")
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "WatchLink/1.0 (Android)")
        }
        try {
            connection.connect()
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("下载失败：HTTP $code")
            val total = connection.contentLengthLong
            connection.inputStream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        done += read
                        if (total > 0) {
                            _state.update { it.copy(installProgress = (done.toFloat() / total).coerceIn(0f, 1f)) }
                        }
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
        if (target.length() < 1024) throw IOException("下载内容为空")
        return target
    }

    // ------------------------------------------------------------- 应用操作

    fun uninstall(app: InstalledApp) = runAppAction("正在卸载 ${app.displayLabel}") {
        repo.uninstall(app.packageName)
    }

    fun clearData(app: InstalledApp) = runAppAction("正在清除数据") {
        repo.clearData(app.packageName)
    }

    fun forceStop(app: InstalledApp) = runAppAction("正在停止 ${app.displayLabel}") {
        repo.forceStop(app.packageName)
    }

    fun setEnabled(app: InstalledApp, enabled: Boolean) = runAppAction("正在处理 ${app.displayLabel}") {
        repo.setEnabled(app.packageName, enabled)
    }

    private fun runAppAction(label: String, action: suspend () -> Result<String>) {
        viewModelScope.launch {
            _state.update { it.copy(busy = label) }
            val result = action()
            _state.update { it.copy(busy = null) }
            result.onSuccess { emit(it); loadApps(); loadInfo(silent = true) }
                .onFailure { emit(it.message ?: "操作失败") }
        }
    }

    /** 备份手表上的 APK 到手机，并唤起系统分享面板让用户选择保存位置。 */
    fun backupApk(app: InstalledApp) {
        viewModelScope.launch {
            _state.update { it.copy(busy = "正在导出 ${app.displayLabel}") }
            val result = repo.pullApk(app.packageName)
            _state.update { it.copy(busy = null) }
            result.onSuccess { file ->
                val shared = runCatching { shareFile(file) }
                if (shared.isSuccess) {
                    emit("已导出 ${file.name}")
                    log("备份 ${app.packageName} 成功")
                } else {
                    emit("导出失败：${shared.exceptionOrNull()?.message ?: "无法打开分享面板"}")
                }
            }.onFailure { emit(it.message ?: "导出失败") }
        }
    }

    private fun shareFile(file: File) {
        val context = getApplication<Application>()
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/vnd.android.package-archive"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(Intent.createChooser(intent, "保存 APK").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /**
     * 每 10 秒探活一次。
     *
     * 这个间隔是配合底层 socket 的读超时（20 秒）定的：ADB 连接空闲时读线程会一直阻塞，
     * 一旦超过 20 秒没有收到任何数据，socket 读超时就会直接判定传输层失效。
     * 所以必须保证心跳比它更频繁，否则连着不动 20 秒连接就自己断了。
     */
    private suspend fun heartbeat() {
        while (true) {
            delay(10_000)
            val snapshot = _state.value
            if (snapshot.conn != ConnState.CONNECTED) continue
            // 安装/下载会持续有数据流动，不必插心跳；终端里的命令可能长时间没有输出，
            // 这时反而必须靠心跳维持 socket，否则会被读超时掐断
            if (snapshot.installing || snapshot.downloading || snapshot.connecting ||
                snapshot.busy != null
            ) continue
            if (repo.ping()) continue

            log("心跳失败，连接已中断")
            repo.disconnect()
            _state.update { it.copy(info = null, apps = emptyList(), appsLoading = false, appsError = null) }

            val saved = prefs.device
            if (saved != null && prefs.autoConnect && !manualDisconnect) {
                emit("连接已断开，正在尝试重连")
                val result = repo.connect(saved.ip, saved.connectPort)
                result.onSuccess { device ->
                    manualDisconnect = false
                    prefs.device = device
                    _state.update { it.copy(savedDevice = device, paired = true) }
                    emit("已自动重连 ${device.displayName}")
                    log("自动重连成功 ${device.ip}:${device.connectPort}")
                    loadInfo(silent = true)
                    loadApps()
                }.onFailure { error ->
                    emit("重连失败：${error.message ?: "请手动连接"}")
                    log("自动重连失败：${error.message}")
                }
            } else {
                emit("连接已断开")
            }
        }
    }

    fun trimCaches() {
        viewModelScope.launch {
            _state.update { it.copy(busy = "正在清理手表缓存") }
            val result = repo.trimCaches()
            _state.update { it.copy(busy = null) }
            result.onSuccess { emit(it); loadInfo(silent = true) }
                .onFailure { emit(it.message ?: "清理失败") }
        }
    }

    fun screenshot() {
        viewModelScope.launch {
            _state.update { it.copy(busy = "正在截取手表屏幕") }
            val result = repo.screenshot()
            _state.update { it.copy(busy = null) }
            result.onSuccess { bytes ->
                val saved = runCatching { saveScreenshot(bytes) }
                saved.onSuccess { emit("截图已保存到相册") }
                    .onFailure { emit(it.message ?: "保存截图失败") }
            }.onFailure { emit(it.message ?: "截图失败") }
        }
    }

    private fun saveScreenshot(bytes: ByteArray): String {
        val resolver = getApplication<Application>().contentResolver
        val name = "watchlink_${System.currentTimeMillis()}.png"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/腕联")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("无法创建图片")
            resolver.openOutputStream(uri)?.use { it.write(bytes) } ?: throw IOException("无法写入图片")
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } else {
            val dir = File(
                getApplication<Application>().getExternalFilesDir(Environment.DIRECTORY_PICTURES),
                "腕联"
            ).apply { mkdirs() }
            File(dir, name).writeBytes(bytes)
        }
        return name
    }

    // ------------------------------------------------------------- 终端

    fun setTerminalInput(value: String) {
        // 命令按单行执行，粘贴多行内容时把换行压成空格，避免看起来能跑实际只执行第一行
        _state.update {
            it.copy(terminalInput = value.replace('\n', ' ').replace('\r', ' ').take(ShellInput.MAX_LENGTH))
        }
    }

    fun clearTerminal() {
        // 正在执行时先中断，否则记录清空了、状态还是「运行中」，用户会以为卡死
        if (_state.value.terminalRunning) repo.abortShell()
        _state.update { it.copy(terminal = emptyList()) }
    }

    fun useTerminalCommand(command: String) = _state.update { it.copy(terminalInput = command) }

    /** 给界面用的轻量提示（复制成功等），不需要单独维护一套 Snackbar 逻辑。 */
    fun notify(message: String) = emit(message)

    fun runTerminal(command: String = _state.value.terminalInput) {
        if (_state.value.terminalRunning) {
            emit("上一条命令还在执行，请先等待或点停止")
            return
        }
        if (!repo.isConnected) {
            emit("请先连接手表")
            return
        }
        val resolved = when (val parsed = ShellInput.normalize(command)) {
            is ShellInputResult.Reject -> {
                emit(parsed.message)
                return
            }
            is ShellInputResult.Run -> parsed.command
        }

        val id = System.nanoTime()
        _state.update {
            it.copy(
                terminal = (it.terminal + TerminalEntry(id = id, command = resolved)).takeLast(MAX_TERMINAL_ENTRIES),
                terminalInput = "",
                terminalRunning = true
            )
        }
        pushTerminalHistory(resolved)

        viewModelScope.launch {
            val result = repo.runShell(resolved) { out, err ->
                patchTerminalEntry(id) { it.copy(stdout = out, stderr = err) }
            }
            val finished = result.getOrNull()
            val failure = result.exceptionOrNull()?.message
            _state.update { current ->
                current.copy(
                    terminalRunning = false,
                    terminal = current.terminal.map { entry ->
                        when {
                            entry.id != id -> entry
                            finished != null -> entry.copy(
                                stdout = finished.stdout,
                                stderr = finished.stderr,
                                exitCode = finished.exitCode,
                                running = false,
                                truncated = finished.truncated,
                                aborted = finished.aborted,
                                durationMs = finished.durationMs,
                                error = when {
                                    finished.timedOut ->
                                        "执行超时（${AdbRepository.SHELL_TIMEOUT_MS / 1000} 秒），已自动结束"
                                    finished.aborted -> "已手动停止"
                                    else -> null
                                }
                            )
                            else -> entry.copy(running = false, error = failure ?: "执行失败")
                        }
                    }
                )
            }
            if (result.isFailure) log("命令失败：$resolved（${failure.orEmpty()}）")
        }
    }

    fun abortTerminal() {
        if (!_state.value.terminalRunning) return
        repo.abortShell()
    }

    private fun patchTerminalEntry(id: Long, transform: (TerminalEntry) -> TerminalEntry) {
        _state.update { current ->
            if (current.terminal.none { it.id == id }) current
            else current.copy(terminal = current.terminal.map { if (it.id == id) transform(it) else it })
        }
    }

    private fun pushTerminalHistory(command: String) {
        val updated = (listOf(command) + prefs.terminalHistory.filterNot { it == command })
            .take(MAX_TERMINAL_HISTORY)
        prefs.terminalHistory = updated
        _state.update { it.copy(terminalHistory = updated) }
    }

    // ------------------------------------------------------------- 设置

    fun setTheme(mode: ThemeMode) {
        prefs.themeMode = mode
        _state.update { it.copy(themeMode = mode) }
    }

    fun setAutoConnect(enabled: Boolean) {
        prefs.autoConnect = enabled
        _state.update { it.copy(autoConnect = enabled) }
    }

    fun log(line: String) {
        val stamp = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
            .format(java.util.Date())
        _state.update { it.copy(logs = (listOf("$stamp  $line") + it.logs).take(80)) }
    }

    private fun emit(message: String) {
        _events.trySend(message)
    }

    private companion object {
        const val MAX_TERMINAL_ENTRIES = 30
        const val MAX_TERMINAL_HISTORY = 30
    }
}
