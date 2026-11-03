package com.wearlink.assistant

import android.app.Application
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.wearlink.assistant.core.AdbRepository
import com.wearlink.assistant.core.NetDiag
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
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
    val searching: Boolean = false,
    val paired: Boolean = false,
    val error: String? = null,

    /** 默认关：扫描会访问局域网，Android 16 起会触发系统「本地网络」授权框，必须由用户主动开启。 */
    val discoveryOn: Boolean = false,
    val discovering: Boolean = false,
    val discovered: List<DiscoveredService> = emptyList(),

    /** 「本地网络」权限是否已授予。false 时连接页会显示去授权的入口。 */
    val localNetGranted: Boolean = true,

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
            // 只要之前配对过就进入「已配对」态：密钥在 Keystore 里，不用再抄一次配对码
            paired = prefs.device != null,
            ip = prefs.lastIp,
            pairPort = prefs.lastPairPort,
            code = prefs.lastCode,
            connectPort = prefs.lastConnectPort,
            history = prefs.history,
            terminalHistory = prefs.terminalHistory,
            themeMode = prefs.themeMode,
            autoConnect = prefs.autoConnect,
            // 一开始就带上真实权限状态，避免首次进页面闪一下「已授权」
            localNetGranted = hasLocalNetworkPermission(),
            device = repo.currentDevice,
            conn = repo.state.value
        )
    )
    val state: StateFlow<WatchUiState> = _state.asStateFlow()

    private val _events = Channel<String>(Channel.BUFFERED)

    /** 用户主动断开后，心跳不应再把连接自动拉起来。 */
    @Volatile
    private var manualDisconnect = false

    /** 「自动发现」开关的操作序号，用来丢弃等待权限期间已被撤销的那次操作。 */
    private var discoverySeq = 0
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

        // 刻意不在这里启动 mDNS，也不自动重连。
        //
        // Android 16 / ColorOS 的「本地网络」是按进程会话授权的：应用一起来就发组播、
        // 建 TCP，系统就会弹一次「腕联想要连接到本地网络中的设备」，用户每次开 App 都被拦一次。
        // 改成只有用户点「连接手表 / 重新扫描 / 打开自动发现」时才触网，弹窗时机可预期。
        refreshLocalNetPermission()
    }

    /** 系统设置里改过权限、或系统对话框返回后，同步一次状态给界面用。 */
    fun refreshLocalNetPermission() {
        val granted = hasLocalNetworkPermission()
        _state.update { if (it.localNetGranted == granted) it else it.copy(localNetGranted = granted) }
    }

    /**
     * 动作前确保有本地网络权限。已授予直接返回，否则弹系统对话框并等用户选择。
     * 用户拒绝时给出可照做的提示，不让界面空转。
     */
    private suspend fun ensureLocalNetwork(): Boolean {
        if (hasLocalNetworkPermission()) {
            _state.update { it.copy(localNetGranted = true) }
            return true
        }
        val request = app.requestLocalNetwork
        val granted = if (request == null) {
            // Activity 已销毁（比如从最近任务里滑掉），这次请求没意义
            false
        } else {
            try {
                request()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
        }
        _state.update { it.copy(localNetGranted = granted) }
        if (!granted) {
            _state.update {
                it.copy(
                    error = "没有「本地网络」权限，无法扫描或连接手表。" +
                        "请点页面上方的权限提示条授权，或到系统设置 → 应用 → 腕联 → 权限里允许"
                )
            }
        }
        return granted
    }

    /** 用户主动点「授予本地网络权限」时调用。 */
    fun requestLocalNetworkNow() {
        if (_state.value.connecting || _state.value.pairing) return
        viewModelScope.launch { ensureLocalNetwork() }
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
            // 换了网络（比如从家里 Wi-Fi 切到手机热点）后，表单里还留着旧网段的 IP，
            // 这时候直接用手表的真实地址覆盖，否则用户点连接一定失败
            val staleIp = current.ip.isNotBlank() && NetDiag.subnetMismatchHint(current.ip) != null
            current.copy(
                discovered = list,
                ip = when {
                    current.ip.isBlank() -> anyHost ?: current.ip
                    staleIp && anyHost != null -> anyHost
                    else -> current.ip
                },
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
        // 等系统权限框期间用户可能又把开关关掉，这里用一个序号丢弃过期的结果
        val seq = ++discoverySeq
        if (!enabled) {
            _state.update {
                it.copy(discoveryOn = false, discovering = false, discovered = emptyList())
            }
            app.discovery.stop()
            return
        }
        viewModelScope.launch {
            // 用户主动打开开关，才申请权限、才发第一包组播
            if (!ensureLocalNetwork()) {
                if (seq == discoverySeq) {
                    _state.update { it.copy(discoveryOn = false, discovering = false) }
                }
                return@launch
            }
            if (seq != discoverySeq) return@launch
            _state.update { it.copy(discoveryOn = true, discovering = true, error = null) }
            app.discovery.start()
            log("开始局域网发现")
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
            if (!ensureLocalNetwork()) return@launch
            _state.update { it.copy(pairing = true, error = null) }
            val result = repo.pair(current.ip, port, current.code)
            _state.update { it.copy(pairing = false) }
            result.onSuccess {
                prefs.lastIp = current.ip
                prefs.lastPairPort = current.pairPort
                prefs.lastCode = ""
                _state.update { it.copy(paired = true, error = null) }
                log("配对成功 ${current.ip}:$port")
                emit("配对成功，正在建立连接…")

                // 配对只是交换密钥，真正连上还得找连接端口；这里一步做完，用户不用再手动点
                _state.update { it.copy(connecting = true, searching = true) }
                val service = rediscoverConnect(current.ip, force = true)
                if (service == null) {
                    _state.update {
                        it.copy(
                            connecting = false,
                            searching = false,
                            error = if (hasLocalNetworkPermission()) {
                                "已配对，但没找到连接端口。请确认手表「无线调试」页面已打开，然后点「重新扫描连接」"
                            } else {
                                discoveryErrorMessage()
                            }
                        )
                    }
                    log("配对成功，但未发现 _adb-tls-connect 服务")
                    return@onSuccess
                }
                prefs.lastConnectPort = service.port.toString()
                _state.update {
                    it.copy(ip = service.host, connectPort = service.port.toString())
                }
                val conn = repo.connect(service.host, service.port)
                _state.update { it.copy(connecting = false, searching = false) }
                conn.onSuccess { device -> onConnected(device, "已连接 ${device.displayName}") }
                    .onFailure { error ->
                        _state.update { it.copy(error = error.message ?: "连接失败，请点「连接手表」重试") }
                        log("配对后自动连接失败：${error.message}")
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
            if (!ensureLocalNetwork()) return@launch
            _state.update { it.copy(connecting = true, error = null) }
            val result = repo.connect(current.ip, port)
            _state.update { it.copy(connecting = false) }
            result.onSuccess { device -> onConnected(device, "已连接 ${device.displayName}") }
                .onFailure { error ->
                    _state.update { it.copy(error = error.message ?: "连接失败") }
                    log("连接失败：${error.message}")
                }
        }
    }

    /**
     * 连接上次的设备：先试记住的端口，不通说明手表的 adbd 重启过、端口变了，
     * 这时靠 mDNS 找回 `_adb-tls-connect` 的新端口直接连上——密钥早就配对过，不需要配对码。
     */
    fun connectSaved() {
        val saved = _state.value.savedDevice ?: prefs.device ?: return
        viewModelScope.launch {
            if (!ensureLocalNetwork()) return@launch
            _state.update { it.copy(connecting = true, searching = true, error = null) }
            val result = connectSmart(saved)
            _state.update { it.copy(connecting = false, searching = false) }
            result.onSuccess { device -> onConnected(device, "已重新连接 ${device.displayName}") }
                .onFailure { error ->
                    _state.update {
                        it.copy(
                            error = error.message
                                ?: "连接失败，请确认手表已打开「无线调试」并与手机在同一网络"
                        )
                    }
                    log("重新连接失败：${error.message}")
                }
        }
    }

    /** 强制丢弃缓存、重新扫描端口再连接（端口变化或换了网络时用）。 */
    fun rescanAndConnect() {
        if (_state.value.connecting) return
        viewModelScope.launch {
            if (!ensureLocalNetwork()) return@launch
            _state.update { it.copy(connecting = true, searching = true, error = null) }
            ensureDiscovery()
            // 「重新扫描连接」的目的就是找回变化后的端口，用缓存等于没重扫
            app.discovery.refresh()
            val saved = _state.value.savedDevice ?: prefs.device
            val service = rediscoverConnect(saved?.ip.orEmpty(), force = false)
            if (service == null) {
                _state.update {
                    it.copy(
                        connecting = false,
                        searching = false,
                        error = discoveryErrorMessage()
                    )
                }
                return@launch
            }
            prefs.lastConnectPort = service.port.toString()
            _state.update { it.copy(ip = service.host, connectPort = service.port.toString()) }
            val result = repo.connect(service.host, service.port)
            _state.update { it.copy(connecting = false, searching = false) }
            result.onSuccess { device -> onConnected(device, "已连接 ${device.displayName}") }
                .onFailure { error ->
                    _state.update { it.copy(error = error.message ?: "连接失败") }
                }
        }
    }

    /** 点扫描结果里的「连接」服务：已配对过就直接连，没配对过给出明确提示。 */
    fun connectDiscovered(service: DiscoveredService) {
        if (service.pairing) {
            useService(service)
            return
        }
        if (!_state.value.paired && prefs.device == null) {
            _state.update {
                it.copy(
                    error = "这是连接端口，首次使用需要先配对：请在手表上打开「无线调试 → 使用配对码配对设备」"
                )
            }
            return
        }
        _state.update { it.copy(ip = service.host, connectPort = service.port.toString(), error = null) }
        viewModelScope.launch {
            if (!ensureLocalNetwork()) return@launch
            _state.update { it.copy(connecting = true) }
            val result = repo.connect(service.host, service.port)
            _state.update { it.copy(connecting = false) }
            result.onSuccess { device -> onConnected(device, "已连接 ${device.displayName}") }
                .onFailure { error ->
                    _state.update { it.copy(error = error.message ?: "连接失败") }
                }
        }
    }

    fun resetPairing() {
        _state.update { it.copy(paired = false, connectPort = "", error = null) }
    }

    // ------------------------------------------------------------- 连接辅助

    private fun onConnected(device: WatchDevice, message: String = "已连接 ${device.displayName}") {
        manualDisconnect = false
        prefs.device = device
        prefs.lastIp = device.ip
        prefs.lastConnectPort = device.connectPort.toString()
        _state.update {
            it.copy(
                device = device,
                savedDevice = device,
                paired = true,
                ip = device.ip,
                connectPort = device.connectPort.toString(),
                connecting = false,
                searching = false,
                error = null
            )
        }
        emit(message)
        log("已连接 ${device.displayName} ${device.ip}:${device.connectPort}")
        loadInfo(silent = true)
        loadApps()
    }

    /**
     * 先按记住的端口连；连不上再靠 mDNS 找新端口。
     * 手表的无线调试端口在 adbd 重启后会变，但配对密钥是持久的，所以只是「换端口」，不需要重新配对。
     */
    private suspend fun connectSmart(target: WatchDevice): Result<WatchDevice> {
        // 没开 Wi-Fi 也没开热点时，扫也是白扫，直接说清楚，别让用户等 8 秒
        if (NetDiag.localAddresses().isEmpty()) {
            return Result.failure(
                IOException("手机当前没有局域网地址。请先连上 Wi-Fi，或打开个人热点让手表连上后再试")
            )
        }

        // 换了网络（家里 Wi-Fi → 手机热点）后旧 IP 必然不通。先看网段：
        // 不在任何网段就跳过直连，省掉一次 1.2 秒的必然失败
        val stale = NetDiag.subnetMismatchHint(target.ip) != null
        if (!stale) {
            val direct = repo.connect(target.ip, target.connectPort)
            if (direct.isSuccess) return direct
            // 用户关掉「端口变化自动找回」时直接返回主连接的错误，不要白等一轮扫描
            if (!prefs.autoConnect) return direct
        } else {
            log("手表地址 ${target.ip} 不在本机网段，直接重新发现")
        }

        log("端口 ${target.connectPort} 不可用，开始重新发现")
        // 直连都失败了，缓存里的旧端口肯定没用，强制重扫
        val service = rediscoverConnect(target.ip, force = true)
            ?: return Result.failure(IOException(discoveryErrorMessage()))
        if (service.host == target.ip && service.port == target.connectPort) {
            // 重新发现的还是同一个地址端口，说明问题不在端口（多半是无线调试关着或 IP 过期）。
            // 这里没有 direct 可返回（可能压根没直连过），给一句能照做的提示。
            return Result.failure(
                IOException(
                    NetDiag.subnetMismatchHint(target.ip)
                        ?: "手表在 ${target.ip}:${target.connectPort} 上没有响应，" +
                        "请确认手表「无线调试」已打开，并与手机处于同一网络"
                )
            )
        }

        prefs.lastConnectPort = service.port.toString()
        _state.update { it.copy(ip = service.host, connectPort = service.port.toString()) }
        log("发现新端口 ${service.host}:${service.port}")
        return repo.connect(service.host, service.port)
    }

    /** 等 mDNS 报出连接端口。preferredIp 优先，找不到就退而取任意一台。 */
    private suspend fun rediscoverConnect(
        preferredIp: String,
        force: Boolean = false
    ): DiscoveredService? {
        ensureDiscovery()
        if (force) app.discovery.refresh()

        fun pick(list: List<DiscoveredService>): DiscoveredService? =
            list.firstOrNull { !it.pairing && preferredIp.isNotBlank() && it.host == preferredIp }
                ?: list.firstOrNull { !it.pairing }

        pick(app.discovery.services.value)?.let { return it }
        return withTimeoutOrNull(DISCOVERY_WAIT_MS) {
            app.discovery.services.mapNotNull { pick(it) }.firstOrNull()
        }
    }

    private fun ensureDiscovery() {
        if (!app.discovery.isRunning) app.discovery.start()
        if (!_state.value.discoveryOn) {
            _state.update { it.copy(discoveryOn = true, discovering = true) }
        }
    }

    /** 发现失败时给最有用的那句提示：Android 16+ 的本地网络权限没给，扫什么都白搭。 */
    private fun discoveryErrorMessage(): String {
        if (!hasLocalNetworkPermission()) {
            return "系统还没授予「本地网络」权限，无法扫描局域网。请到「设置 → 应用 → 腕联 → 权限」中允许"
        }
        return "没有发现手表。请确认：① 手表「无线调试」已打开；② 手表已连上这个热点（" +
            "手表 Wi-Fi 里选「保持连接」）；③ 刚切换过网络的，把手表无线调试关掉再打开一次，" +
            "让它的调试端口绑定到新网段"
    }

    private fun hasLocalNetworkPermission(): Boolean {
        if (Build.VERSION.SDK_INT < 36) return true
        // 有些 ROM 的系统清单里还没有这个权限，查不到就当作不受限。
        // 否则 checkSelfPermission 恒为 DENIED，会把连接直接堵死，比弹窗更糟。
        val declared = runCatching {
            getApplication<Application>().packageManager
                .getPermissionInfo(LOCAL_NETWORK_PERMISSION, 0)
        }.isSuccess
        if (!declared) return true
        return ContextCompat.checkSelfPermission(
            getApplication(),
            LOCAL_NETWORK_PERMISSION
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun disconnect() {
        manualDisconnect = true
        repo.abortShell()
        repo.disconnect()
        _state.update {
            it.copy(pairing = false, connecting = false, searching = false, apps = emptyList(), info = null)
        }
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

            // 掉线后不再在后台自动重连：重连要访问局域网，Android 16 会再弹一次授权框，
            // 而这时候用户多半不在连接页，弹窗只会莫名其妙。交给用户点「连接手表」触发。
            if (manualDisconnect) {
                emit("已断开连接")
            } else {
                emit("连接已断开，点「连接手表」可重新连接")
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

        /** 等 mDNS 报出连接端口的时长。首轮查询 0.8 秒就会发出，正常一两秒内有结果。 */
        const val DISCOVERY_WAIT_MS = 8_000L

        /** Android 16+ 的本地网络权限。用字面量，避免低版本 SDK 上引用不到常量。 */
        const val LOCAL_NETWORK_PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"
    }
}
