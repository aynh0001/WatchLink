package com.wearlink.assistant.core

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.flyfishxu.kadb.Kadb
import com.flyfishxu.kadb.cert.KadbCert
import com.flyfishxu.kadb.shell.AdbShellPacket
import com.flyfishxu.kadb.shell.AdbShellStream
import com.wearlink.assistant.data.AppLabels
import com.wearlink.assistant.data.AppKind
import com.wearlink.assistant.data.ConnState
import com.wearlink.assistant.data.DeviceInfo
import com.wearlink.assistant.data.InstalledApp
import com.wearlink.assistant.data.WatchDevice
import com.wearlink.assistant.data.WatchNames
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okio.Buffer
import okio.ForwardingSource
import okio.source
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/** 一条 shell 命令的执行结果。exitCode 为 null 表示输出被截断或中途中断。 */
data class ShellResult(
    val stdout: String,
    val stderr: String,
    val exitCode: Int?,
    val truncated: Boolean,
    val timedOut: Boolean,
    val aborted: Boolean,
    val durationMs: Long
)

/**
 * ADB 会话封装：配对、连接、Shell、安装、截图、应用管理。
 *
 * 底层使用 Kadb（TLS + SPAKE2），本类只负责会话生命周期、命令拼装与错误翻译。
 */
class AdbRepository(private val context: Context) {

    private val connectLock = Mutex()

    /**
     * 配对用的独立作用域：Kadb.pair() 内部是阻塞 Socket，协程取消打断不了它，
     * 只能放在这里跑、由外层超时放弃等待，避免 UI 一直转圈。
     */
    private val pairScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var kadb: Kadb? = null

    private val _state = MutableStateFlow(ConnState.DISCONNECTED)
    val state = _state.asStateFlow()

    private val _device = MutableStateFlow<WatchDevice?>(null)
    val device = _device.asStateFlow()

    init {
        KadbCert.configure(EncryptedKeyStore(context))
    }

    val isConnected: Boolean
        get() = _state.value == ConnState.CONNECTED && kadb != null

    val currentDevice: WatchDevice?
        get() = _device.value

    // ---------------------------------------------------------------- 配对 / 连接

    suspend fun pair(ip: String, pairPort: Int, code: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(ip.isNotBlank()) { "请填写手表的 IP 地址" }
                require(pairPort in 1..65535) { "配对端口不正确" }
                require(code.length == 6 && code.all { it.isDigit() }) { "配对码为手表上显示的 6 位数字" }

                val host = ip.trim()
                // Kadb.pair() 内部是 new Socket(host, port) + startHandshake()，两者都没有超时。
                // 网络不通时它会卡到系统 SYN 重试耗尽（约两分钟），界面上就是一直转圈。
                // 先用 1.5 秒探一次端口，不通立刻给结论。
                val probe = NetDiag.probeTcp(host, pairPort, 1500)
                if (probe != NetDiag.Probe.OPEN) {
                    throw LocalizedException(NetDiag.describeProbe(probe, host, pairPort))
                }

                // 端口通了仍可能卡在 TLS / SPAKE2，用 async + 超时兜底，保证按钮不会无限转圈
                val task = pairScope.async { Kadb.pair(host, pairPort, code.trim()) }
                val outcome = withTimeoutOrNull(PAIR_TIMEOUT_MS) { task.await() }
                if (outcome == null) {
                    task.cancel()
                    throw LocalizedException(
                        "配对超时（${PAIR_TIMEOUT_MS / 1000} 秒无响应）。" +
                            "请确认手表「使用配对码配对设备」页面没有自动关闭、配对码是最新显示的，然后重新配对"
                    )
                }
            }.recoverCatching { error ->
                if (error is CancellationException && error !is TimeoutCancellationException) throw error
                if (error is LocalizedException) throw error
                throw LocalizedException(enrichError(friendlyError(error), error, ip.trim(), pairPort))
            }
        }

    suspend fun connect(ip: String, port: Int): Result<WatchDevice> = connectLock.withLock {
        withContext(Dispatchers.IO) {
            runCatching {
                require(ip.isNotBlank()) { "请填写手表的 IP 地址" }
                require(port in 1..65535) { "连接端口不正确，请重新打开手表的无线调试页面" }

                _state.value = ConnState.CONNECTING
                closeSession()

                // 先花 1.2 秒确认端口上真的有服务。热点场景里 IP 写错时，
                // 不预检就要等 Kadb 的 10 秒连接超时才报错，体验上像卡死。
                val probe = NetDiag.probeTcp(ip.trim(), port, 1200)
                // ERROR 只代表预检本身出了意外（比如瞬时 IO 异常），还是让 Kadb 完整试一次；
                // 其余四种都是明确的「连不上」，提前报错能省掉十几秒等待
                if (probe == NetDiag.Probe.REFUSED || probe == NetDiag.Probe.TIMEOUT ||
                    probe == NetDiag.Probe.UNREACHABLE || probe == NetDiag.Probe.BLOCKED
                ) {
                    throw LocalizedException(NetDiag.describeProbe(probe, ip.trim(), port))
                }

                val instance = Kadb.create(
                    host = ip.trim(),
                    port = port,
                    connectTimeout = 10_000,
                    socketTimeout = 20_000
                )
                try {
                    val probe = withTimeout(CONNECT_TIMEOUT_MS) {
                        instance.shell("echo wl_probe").allOutput
                    }
                    if (!probe.contains("wl_probe")) {
                        throw IOException("手表无响应，请查看手表屏幕是否弹出调试授权并选择「允许」")
                    }

                    val info = readInfoInternal(instance)
                    kadb = instance
                    val connected = WatchDevice(
                        model = WatchNames.friendly(info.model),
                        ip = ip.trim(),
                        connectPort = port
                    )
                    _device.value = connected
                    _state.value = ConnState.CONNECTED
                    AdbSessionService.start(context, connected)
                    connected
                } catch (error: Throwable) {
                    // 连接失败/超时时必须关掉这个半开会话，否则 socket 与读线程会泄漏
                    runCatching { instance.close() }
                    throw error
                }
            }.recoverCatching { error ->
                // 注意：不能在 onFailure 里 throw，那会让 connect() 抛出异常而非返回 Result.failure
                if (error is CancellationException && error !is TimeoutCancellationException) throw error
                closeSession()
                _device.value = null
                _state.value = ConnState.DISCONNECTED
                if (error is LocalizedException) throw error
                throw LocalizedException(enrichError(friendlyError(error), error, ip.trim(), port))
            }
        }
    }

    fun disconnect() {
        val current = kadb
        kadb = null
        _device.value = null
        _state.value = ConnState.DISCONNECTED
        AdbSessionService.stop(context)
        // 关闭 socket 可能阻塞，放到后台线程，避免在主线程上 ANR
        if (current != null) {
            Thread({ runCatching { current.close() } }, "watchlink-close").start()
        }
    }

    private fun closeSession() {
        runCatching { kadb?.close() }
        kadb = null
    }

    private fun requireKadb(): Kadb = kadb ?: throw IOException("尚未连接手表")

    /** 心跳探测：判断当前 TLS 会话是否还活着。 */
    suspend fun ping(): Boolean = withContext(Dispatchers.IO) {
        runCatching { requireKadb().shell("echo wl_alive").allOutput.contains("wl_alive") }
            .getOrDefault(false)
    }

    // ---------------------------------------------------------------- 终端

    private val shellLock = Mutex()

    @Volatile
    private var activeShell: AdbShellStream? = null

    @Volatile
    private var shellAborted = false

    /** 终端里点「停止」时调用：只结束当前这条 shell 流，不影响 ADB 连接本身。 */
    fun abortShell() {
        shellAborted = true
        val stream = activeShell
        activeShell = null
        if (stream != null) {
            // 关流会发 CLSE 包，属于阻塞写；手表卡住时别把主线程一起拖住
            Thread({ runCatching { stream.close() } }, "watchlink-abort").start()
        }
    }

    /**
     * 执行一条 shell 命令，等价于 `adb shell <command>`。
     *
     * 支持 shell_v2 时边读边回调；输出超过 [maxChars]、超时或手动中断都会关闭这条流，
     * 同一连接上的其它会话（安装、截图等）不受影响。
     */
    suspend fun runShell(
        command: String,
        timeoutMs: Long = SHELL_TIMEOUT_MS,
        maxChars: Int = SHELL_MAX_CHARS,
        onChunk: (stdout: String, stderr: String) -> Unit = { _, _ -> }
    ): Result<ShellResult> = shellLock.withLock {
        withContext(Dispatchers.IO) {
            runCatching {
                val trimmed = command.trim()
                require(trimmed.isNotEmpty()) { "请输入要执行的命令" }

                val k = requireKadb()
                shellAborted = false
                val started = SystemClock.elapsedRealtime()

                // 先按字节缓存、最后整体解码：shell 协议的包边界可能切在多字节字符中间，
                // 逐包 String(ByteArray) 会把中文拆成乱码
                val outBuffer = ByteArrayOutputStream()
                val errBuffer = ByteArrayOutputStream()
                val maxBytes = maxChars * 3
                var truncated = false
                val timedOut = AtomicBoolean(false)
                var exitCode: Int? = null
                var lastEmit = 0L

                fun emitNow() {
                    lastEmit = SystemClock.elapsedRealtime()
                    onChunk(decode(outBuffer), decode(errBuffer))
                }

                if (!k.supportsFeature("shell_v2")) {
                    // Android 11 以下没有 shell_v2 分帧，拿不到 stderr 与退出码，只能整体读取
                    val response = k.shell(trimmed)
                    outBuffer.write(response.output.toByteArray())
                    errBuffer.write(response.errorOutput.toByteArray())
                    exitCode = response.exitCode
                } else {
                    val stream = k.openShell(trimmed)
                    activeShell = stream
                    try {
                        coroutineScope {
                            val watchdog = launch {
                                delay(timeoutMs)
                                if (activeShell === stream) {
                                    timedOut.set(true)
                                    runCatching { stream.close() }
                                }
                            }
                            try {
                                while (true) {
                                    val packet = stream.read()
                                    when (packet) {
                                        is AdbShellPacket.Exit -> {
                                            exitCode = packet.payload.firstOrNull()?.toInt()?.and(0xFF)
                                            break
                                        }
                                        is AdbShellPacket.StdOut -> {
                                            if (outBuffer.size() + errBuffer.size() >= maxBytes) {
                                                truncated = true
                                                break
                                            }
                                            outBuffer.write(packet.payload)
                                        }
                                        is AdbShellPacket.StdError -> {
                                            if (outBuffer.size() + errBuffer.size() >= maxBytes) {
                                                truncated = true
                                                break
                                            }
                                            errBuffer.write(packet.payload)
                                        }
                                    }
                                    val now = SystemClock.elapsedRealtime()
                                    if (now - lastEmit >= 120) emitNow()
                                }
                            } finally {
                                watchdog.cancel()
                            }
                        }
                    } catch (error: Throwable) {
                        // 停止 / 超时 / 输出超限都会主动 close()，阻塞中的 read 随之抛异常，
                        // 这些属于预期路径；其它异常继续上抛。
                        if (!truncated && !timedOut.get() && !shellAborted) throw error
                    } finally {
                        if (activeShell === stream) activeShell = null
                        // 输出被截断时也要关掉这条流，避免 logcat 之类的命令一直占着通道
                        runCatching { stream.close() }
                    }
                }

                var stdout = cleanShellText(decode(outBuffer))
                var stderr = cleanShellText(decode(errBuffer))
                if (stdout.length > maxChars) {
                    stdout = stdout.take(maxChars)
                    truncated = true
                }
                if (stderr.length > maxChars) {
                    stderr = stderr.take(maxChars)
                    truncated = true
                }
                // 最后一次回调用最终文本，避免界面停在半截的中间态
                onChunk(stdout, stderr)

                // 退出码已经拿到说明命令正常结束，此时即使看门狗刚好到点也不算超时
                ShellResult(
                    stdout = stdout,
                    stderr = stderr,
                    exitCode = exitCode,
                    truncated = truncated,
                    timedOut = timedOut.get() && exitCode == null,
                    aborted = shellAborted && exitCode == null,
                    durationMs = SystemClock.elapsedRealtime() - started
                )
            }.recoverCatching { error ->
                if (error is CancellationException && error !is TimeoutCancellationException) throw error
                throw IOException(friendlyShellError(error), error)
            }
        }
    }

    private fun decode(buffer: ByteArrayOutputStream): String =
        String(buffer.toByteArray(), Charsets.UTF_8)

    private fun cleanShellText(raw: CharSequence): String {
        if (raw.isEmpty()) return ""
        var text = raw.toString()
        // shell 输出偶尔带 \r（尤其是 pty 回显），先统一成 \n，否则界面里会整行重叠
        if (text.indexOf('\r') >= 0) text = text.replace("\r\n", "\n").replace('\r', '\n')
        // 去掉 ANSI 颜色控制序列，避免出现 "[0;32m" 之类的乱码
        if (text.indexOf('\u001B') >= 0) {
            text = text.replace(ANSI_REGEX, "")
        }
        return text.trimEnd('\n')
    }

    private fun friendlyShellError(error: Throwable): String {
        val message = error.message.orEmpty()
        return when {
            message.contains("ADB stream closed", true) || message.contains("Stream closed", true) ->
                "命令通道已关闭，请重新连接手表后重试"
            message.contains("EOF", true) -> "命令被中断（连接可能已断开）"
            else -> friendlyError(error)
        }
    }

    // ---------------------------------------------------------------- 设备信息

    suspend fun fetchInfo(): Result<DeviceInfo> = withContext(Dispatchers.IO) {
        runCatching { readInfoInternal(requireKadb()) }
            .recoverCatching { throw IOException(friendlyError(it), it) }
    }

    private fun readInfoInternal(k: Kadb): DeviceInfo {
        val script = """
            echo "@@model=$(getprop ro.product.model)"
            echo "@@maker=$(getprop ro.product.manufacturer)"
            echo "@@release=$(getprop ro.build.version.release)"
            echo "@@sdk=$(getprop ro.build.version.sdk)"
            echo "@@level=$(dumpsys battery | sed -n 's/.*level: *//p' | head -n 1)"
            echo "@@status=$(dumpsys battery | sed -n 's/.*status: *//p' | head -n 1)"
            echo "@@df=$(df -k /data 2>/dev/null | tail -n 1)"
            echo "@@count=$(pm list packages | wc -l)"
        """.trimIndent()

        val output = k.shell(script).allOutput
        val map = output.lineSequence()
            .filter { it.startsWith("@@") }
            .mapNotNull { line ->
                val body = line.removePrefix("@@")
                val key = body.substringBefore('=', "")
                val value = body.substringAfter('=', "").trim()
                if (key.isBlank()) null else key to value
            }
            .toMap()

        // df -k 输出：Filesystem 1K-blocks Used Available Use% Mounted-on
        val dfParts = map["df"].orEmpty().split(' ').filter { it.isNotBlank() }
        val totalKb = dfParts.getOrNull(1)?.toLongOrNull() ?: 0L
        val freeKb = dfParts.getOrNull(3)?.toLongOrNull() ?: 0L

        return DeviceInfo(
            model = map["model"].orEmpty(),
            manufacturer = map["maker"].orEmpty(),
            androidVersion = map["release"].orEmpty(),
            sdk = map["sdk"]?.toIntOrNull() ?: 0,
            battery = map["level"]?.toIntOrNull() ?: -1,
            charging = map["status"]?.toIntOrNull() == 2,
            storageTotal = totalKb * 1024,
            storageFree = freeKb * 1024,
            appCount = map["count"]?.toIntOrNull() ?: 0
        )
    }

    // ---------------------------------------------------------------- 应用列表

    suspend fun listApps(): Result<List<InstalledApp>> = withContext(Dispatchers.IO) {
        runCatching {
            val output = requireKadb().shell(
                """
                echo "@@all"
                pm list packages --show-versioncode -f
                echo "@@user"
                pm list packages -3
                echo "@@disabled"
                pm list packages -d
                """.trimIndent()
            ).allOutput

            val allLines = mutableListOf<String>()
            val userPackages = mutableSetOf<String>()
            val disabledPackages = mutableSetOf<String>()
            var section = 0
            output.lineSequence().forEach { line ->
                when {
                    line.startsWith("@@all") -> section = 1
                    line.startsWith("@@user") -> section = 2
                    line.startsWith("@@disabled") -> section = 3
                    line.startsWith("package:") && section == 1 -> allLines += line
                    line.startsWith("package:") && section == 2 -> userPackages += line.substringAfter("package:").trim()
                    line.startsWith("package:") && section == 3 -> disabledPackages += line.substringAfter("package:").trim()
                }
            }

            allLines.mapNotNull { line ->
                val body = line.removePrefix("package:")
                val path = body.substringBefore('=')
                val tail = body.substringAfter('=', "")
                val packageName = tail.substringBefore(' ').trim()
                if (packageName.isBlank()) return@mapNotNull null
                val versionCode = tail.substringAfter("versionCode:", "0").trim().toLongOrNull() ?: 0L
                val isSystem = packageName !in userPackages
                InstalledApp(
                    packageName = packageName,
                    versionName = if (versionCode > 0) "v$versionCode" else "",
                    versionCode = versionCode,
                    isSystem = isSystem,
                    label = AppLabels.resolve(packageName) ?: AppLabels.humanize(packageName),
                    kind = if (isSystem) AppKind.SYSTEM else AppLabels.kindOf(packageName),
                    enabled = packageName !in disabledPackages
                )
            }.sortedWith(
                compareBy<InstalledApp> { it.isSystem }
                    .thenBy { it.kind == AppKind.APP }
                    .thenBy { it.displayLabel.lowercase() }
            )
        }.recoverCatching { throw IOException(friendlyError(it), it) }
    }

    // ---------------------------------------------------------------- 安装

    suspend fun install(apk: File, onProgress: (Float) -> Unit): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val k = requireKadb()
                val total = apk.length().coerceAtLeast(1L)
                onProgress(0f)

                if (k.supportsFeature("cmd")) {
                    var sent = 0L
                    k.execCmd("package", "install", "-S", total.toString(), "-r", "-t").use { stream ->
                        apk.source().use { source ->
                            val counting = object : ForwardingSource(source) {
                                override fun read(sink: Buffer, byteCount: Long): Long {
                                    val read = super.read(sink, byteCount)
                                    if (read > 0) {
                                        sent += read
                                        onProgress((sent.toFloat() / total).coerceIn(0f, 1f))
                                    }
                                    return read
                                }
                            }
                            stream.sink.writeAll(counting)
                            stream.sink.flush()
                        }
                        val response = stream.source.readUtf8()
                        if (!response.contains("Success")) {
                            throw IOException(installErrorMessage(response))
                        }
                    }
                } else {
                    k.install(apk, "-r", "-t")
                    onProgress(1f)
                }
                onProgress(1f)
            }.recoverCatching { throw IOException(installErrorMessage(it.message ?: ""), it) }
        }

    // ---------------------------------------------------------------- 应用操作

    suspend fun uninstall(packageName: String): Result<String> = shellAction(
        "pm uninstall --user 0 $packageName",
        "已卸载",
        success = { it.contains("Success") }
    )

    suspend fun clearData(packageName: String): Result<String> = shellAction(
        "pm clear $packageName",
        "已清除数据",
        success = { it.contains("Success") }
    )

    suspend fun forceStop(packageName: String): Result<String> = shellAction(
        "am force-stop $packageName",
        "已强制停止",
        success = { true }
    )

    suspend fun setEnabled(packageName: String, enabled: Boolean): Result<String> = shellAction(
        if (enabled) "pm enable $packageName" else "pm disable-user --user 0 $packageName",
        if (enabled) "已启用" else "已停用",
        success = { it.contains("new state") || it.contains("enabled") || it.contains("disabled") }
    )

    suspend fun trimCaches(): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val k = requireKadb()
            val before = readInfoInternal(k)
            val targetKb = ((before.storageFree + 400L * 1024 * 1024) / 1024).coerceAtLeast(2048L)
            val output = k.shell("pm trim-caches ${targetKb}K").allOutput
            val denied = output.contains("Exception", true) || output.contains("Error", true) ||
                output.contains("denied", true) || output.contains("Permission", true)
            if (denied) throw IOException("手表系统拒绝了缓存清理（需要系统权限），可改用「应用管理」逐个清除应用数据")
            val after = readInfoInternal(k)
            val freed = (after.storageFree - before.storageFree).coerceAtLeast(0L)
            if (freed > 1024 * 1024) "已释放 ${formatBytes(freed)} 空间" else "缓存已是最简状态"
        }.recoverCatching { throw IOException(friendlyError(it), it) }
    }

    private suspend fun shellAction(
        command: String,
        successText: String,
        success: (String) -> Boolean
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val output = requireKadb().shell(command).allOutput
            if (!success(output)) throw IOException(output.ifBlank { "操作失败" })
            successText
        }.recoverCatching { throw IOException(friendlyError(it), it) }
    }

    // ---------------------------------------------------------------- 截图 / 备份

    suspend fun screenshot(): Result<ByteArray> = withContext(Dispatchers.IO) {
        runCatching {
            val k = requireKadb()
            val remote = "/data/local/tmp/wl_shot_${System.currentTimeMillis()}.png"
            val shot = k.shell("screencap -p $remote").allOutput
            if (shot.contains("Permission denied")) throw IOException("手表拒绝了截图权限")
            val buffer = Buffer()
            k.pull(buffer, remote)
            runCatching { k.shell("rm -f $remote") }
            val bytes = buffer.readByteArray()
            if (bytes.size < 1024) throw IOException("截图失败，手表返回空数据")
            bytes
        }.recoverCatching { throw IOException(friendlyError(it), it) }
    }

    suspend fun pullApk(packageName: String): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val k = requireKadb()
            val path = k.shell("pm path $packageName").allOutput
                .lineSequence()
                .firstOrNull { it.startsWith("package:") }
                ?.removePrefix("package:")
                ?.trim()
                ?: throw IOException("未找到该应用的安装包")
            val target = File(
                context.getExternalFilesDir("backup") ?: context.filesDir,
                "$packageName-${System.currentTimeMillis()}.apk"
            )
            target.parentFile?.mkdirs()
            k.pull(target, path)
            target
        }.recoverCatching { throw IOException(friendlyError(it), it) }
    }

    // ---------------------------------------------------------------- 错误翻译

    private fun installErrorMessage(raw: String): String {
        val text = raw.trim()
        return when {
            text.contains("INSTALL_FAILED_VERSION_DOWNGRADE") -> "安装失败：手表上已存在更高版本"
            text.contains("INSTALL_FAILED_UPDATE_INCOMPATIBLE") -> "安装失败：与已安装版本签名不一致，请先卸载"
            text.contains("INSTALL_FAILED_INSUFFICIENT_STORAGE") -> "安装失败：手表存储空间不足"
            text.contains("INSTALL_FAILED_USER_RESTRICTED") -> "安装失败：手表限制了该安装操作"
            text.contains("INSTALL_PARSE_FAILED") -> "安装失败：APK 解析失败，可能文件损坏"
            text.contains("Success") -> "安装完成"
            text.isBlank() -> "安装失败，未获取到手表返回信息"
            else -> "安装失败：$text"
        }
    }

    private fun friendlyError(error: Throwable): String {
        val message = error.message.orEmpty()
        val name = error::class.java.simpleName
        return when {
            error is SecurityException || message.contains("EPERM", true) || message.contains("EACCES", true) ->
                "系统拦截了本地网络访问。请在弹窗里选「允许」，或到 设置 → 应用 → 腕联 → 权限 里开启「本地网络」"
            message.contains("unauthorized", true) -> "手表未授权，请在手表弹窗中点击「允许」"
            message.contains("Connection refused", true) -> "端口拒绝连接，无线调试端口可能已变化，请重新打开手表无线调试"
            error is TimeoutCancellationException -> "连接超时，请确认手机与手表在同一 Wi-Fi，且手表已点「允许」调试"
            message.contains("timeout", true) || message.contains("timed out", true) ||
                error is java.net.SocketTimeoutException -> "连接超时，请确认手机与手表在同一 Wi-Fi"
            message.contains("unable to resolve host", true) || error is java.net.UnknownHostException -> "无法解析地址，请检查 IP"
            message.contains("Pairing failed", true) || message.contains("pair", true) && message.contains("fail", true) -> "配对失败，请确认配对码与配对端口正确"
            message.contains("No route to host", true) || error is java.net.NoRouteToHostException -> "网络不可达，请关闭手机 VPN 后重试"
            name.contains("AdbAuth", true) -> "认证被拒绝，请重新配对"
            message.isBlank() -> "操作失败（$name）"
            else -> message
        }
    }

    /**
     * 网络类失败时补一句「为什么」：手机开热点最常见的坑是手表报的 IP 还停在上一张 Wi-Fi 的网段，
     * 这时 TCP 必然不通，但原始报错只有一句 timeout，用户无从判断。
     */
    private fun enrichError(base: String, error: Throwable, ip: String, port: Int): String {
        val networkish = error is java.net.SocketTimeoutException ||
            error is java.net.ConnectException ||
            error is java.net.NoRouteToHostException ||
            error is TimeoutCancellationException ||
            error.message?.contains("timed out", true) == true ||
            error.message?.contains("timeout", true) == true
        if (!networkish) return base

        // 端口拒绝连接已经说明了原因（端口变了），网段信息反而干扰
        if (error is java.net.ConnectException &&
            error.message?.contains("refused", true) == true
        ) return base

        NetDiag.subnetMismatchHint(ip)?.let { return it }
        return base
    }

    /** 已经是给用户看的中文提示，不要再被 [friendlyError] 二次翻译。 */
    private class LocalizedException(message: String) : IOException(message)

    companion object {
        private const val CONNECT_TIMEOUT_MS = 30_000L

        /** 配对整体超时。超过这个时间还没握手完，基本可以确定手表侧卡住了。 */
        private const val PAIR_TIMEOUT_MS = 20_000L

        /** 单条命令的兜底超时，避免 logcat / top 这类长驻命令把通道占死。 */
        const val SHELL_TIMEOUT_MS = 60_000L

        /** 单条命令最多保留的字符数，超出后主动结束命令。 */
        const val SHELL_MAX_CHARS = 32_000

        private val ANSI_REGEX = Regex("\u001B\\[[0-9;?]*[ -/]*[@-~]")

        fun formatBytes(bytes: Long): String {
            if (bytes <= 0) return "0 B"
            val units = listOf("B", "KB", "MB", "GB", "TB")
            var value = bytes.toDouble()
            var index = 0
            while (value >= 1024 && index < units.lastIndex) {
                value /= 1024
                index++
            }
            return if (index == 0) "${value.toInt()} ${units[index]}"
            else String.format(java.util.Locale.US, "%.1f %s", value, units[index])
        }
    }
}
