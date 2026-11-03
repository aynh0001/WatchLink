package com.wearlink.assistant.core

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import com.wearlink.assistant.data.DiscoveredService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * 局域网手表发现。两条通道并行，结果合并去重：
 *
 *  1. [MdnsScanner]：自己收发 UDP 5353，可绑定热点网卡（ap0）。热点场景下只有它能工作。
 *  2. [NsdManager]：系统实现，作为兜底。
 *
 * 手表无线调试会注册两个服务：
 *  - `_adb-tls-pairing._tcp`  配对端口（只在使用配对码页面时短暂存在）
 *  - `_adb-tls-connect._tcp`  连接端口（打开无线调试后一直存在，配对过的设备靠它免配对码重连）
 */
class MdnsDiscovery(private val context: Context) {

    private val nsdManager: NsdManager? = context.getSystemService(NsdManager::class.java)
    private val wifiManager: WifiManager? =
        context.applicationContext.getSystemService(WifiManager::class.java)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val resolveQueue = Channel<Pair<NsdServiceInfo, Boolean>>(Channel.UNLIMITED)

    private val _services = MutableStateFlow<List<DiscoveredService>>(emptyList())
    val services = _services.asStateFlow()

    /** 两路结果分开保存，输出时合并去重，避免互相覆盖。 */
    @Volatile
    private var scannerResults: List<DiscoveredService> = emptyList()
    private val nsdResults = mutableListOf<DiscoveredService>()

    private val scanner = MdnsScanner { list ->
        // stop() 之后可能还有一包在途，别让它把刚清空的列表又填回去
        if (running) {
            scannerResults = list
            publish()
        }
    }

    private val listeners = mutableListOf<NsdManager.DiscoveryListener>()
    private var multicastLock: WifiManager.MulticastLock? = null

    /** 扫描线程会读它判断要不要丢弃在途结果，必须是 volatile。 */
    @Volatile
    private var running = false
    private val resolving = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    init {
        scope.launch {
            for ((info, pairing) in resolveQueue) {
                resolveWithRetry(info, pairing)
            }
        }
    }

    val isRunning: Boolean get() = running

    fun start() {
        if (running) return
        running = true
        nsdResults.clear()
        scannerResults = emptyList()
        publish()
        acquireMulticast()
        scanner.start()
        startNsd()
    }

    fun stop() {
        running = false
        scanner.stop()
        stopNsd()
        nsdResults.clear()
        scannerResults = emptyList()
        resolving.clear()
        runCatching { multicastLock?.release() }
        multicastLock = null
        publish()
    }

    /** 清缓存并立刻重新查询一次（用于「刷新端口」）。 */
    fun refresh() {
        if (!running) {
            start()
            return
        }
        scanner.clearCache()
        nsdResults.clear()
        scannerResults = emptyList()
        publish()
        // NsdManager 的 stop 是异步的，紧接着 start 会报 listener already in use，
        // 这里让出一条时间给它退干净，再重新开始监听
        stopNsd()
        scope.launch {
            delay(300)
            if (running) startNsd()
        }
    }

    fun shutdown() {
        stop()
        scope.cancel()
    }

    // ------------------------------------------------------------------ NsdManager 兜底

    private fun startNsd() {
        val nsd = nsdManager ?: return
        listOf(
            "_adb-tls-pairing._tcp" to true,
            "_adb-tls-connect._tcp" to false
        ).forEach { (type, pairing) ->
            val listener = object : NsdManager.DiscoveryListener {
                override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) = Unit
                override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) = Unit
                override fun onDiscoveryStarted(serviceType: String?) = Unit
                override fun onDiscoveryStopped(serviceType: String?) = Unit

                override fun onServiceFound(info: NsdServiceInfo?) {
                    if (info != null) resolveQueue.trySend(info to pairing)
                }

                override fun onServiceLost(info: NsdServiceInfo?) {
                    if (info == null) return
                    nsdResults.removeAll { it.name == info.serviceName }
                    publish()
                }
            }
            runCatching { nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener) }
            listeners += listener
        }
    }

    private fun stopNsd() {
        val nsd = nsdManager ?: return
        listeners.forEach { listener -> runCatching { nsd.stopServiceDiscovery(listener) } }
        listeners.clear()
    }

    /** 系统 resolve 偶尔失败（多网卡、刚切网时），失败后重试几次，不能只试一次就放弃。 */
    private suspend fun resolveWithRetry(info: NsdServiceInfo, pairingHint: Boolean) {
        repeat(3) { attempt ->
            if (!running) return
            val resolved = resolveOnce(info)
            if (resolved != null) {
                val address = resolved.host ?: return
                // 只接受 IPv4：手表报的 IPv6 多是 fe80:: 链路本地地址，没有 zone id 连不通，
                // 这类结果交给自建扫描器（它只认 A 记录）处理
                if (address !is java.net.Inet4Address) return
                val host = address.hostAddress ?: return
                val service = DiscoveredService(
                    name = resolved.serviceName ?: host,
                    host = host,
                    port = resolved.port,
                    pairing = when {
                        !resolved.serviceType.isNullOrBlank() -> resolved.serviceType.contains("pairing")
                        else -> pairingHint
                    }
                )
                nsdResults.removeAll { it.name == service.name || (it.host == service.host && it.port == service.port) }
                nsdResults += service
                publish()
                return
            }
            if (attempt < 2) delay(1200)
        }
    }

    @Suppress("DEPRECATION")
    private suspend fun resolveOnce(info: NsdServiceInfo): NsdServiceInfo? {
        val nsd = nsdManager ?: return null
        val key = "${info.serviceName}:${info.serviceType}"
        if (!resolving.add(key)) return null
        val result = suspendCancellableCoroutine<NsdServiceInfo?> { continuation ->
            var resumed = false
            runCatching {
                nsd.resolveService(info, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) {
                        if (!resumed) {
                            resumed = true
                            continuation.resume(null)
                        }
                    }

                    override fun onServiceResolved(serviceInfo: NsdServiceInfo?) {
                        if (!resumed) {
                            resumed = true
                            continuation.resume(serviceInfo)
                        }
                    }
                })
            }.onFailure {
                if (!resumed) {
                    resumed = true
                    continuation.resume(null)
                }
            }
        }
        resolving -= key
        return result
    }

    // ------------------------------------------------------------------ 合并输出

    private fun publish() {
        _services.value = merge(scannerResults, nsdResults)
    }

    /** 同 host:port 视为同一条；配对类型优先保留（用户更需要它的提示）。 */
    private fun merge(
        a: List<DiscoveredService>,
        b: List<DiscoveredService>
    ): List<DiscoveredService> {
        val map = LinkedHashMap<String, DiscoveredService>()
        (a + b).forEach { service ->
            val key = "${service.host}:${service.port}"
            val existing = map[key]
            map[key] = when {
                existing == null -> service
                existing.pairing == service.pairing -> existing
                service.pairing -> service
                else -> existing
            }
        }
        return map.values.sortedWith(
            compareByDescending<DiscoveredService> { it.pairing }.thenBy { it.name }
        )
    }

    private fun acquireMulticast() {
        runCatching {
            multicastLock = wifiManager?.createMulticastLock("watchlink-mdns")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }
}
