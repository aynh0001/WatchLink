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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * 局域网手表发现。
 *
 * 手表无线调试会注册两个 mDNS 服务：
 *  - _adb-tls-pairing._tcp  配对端口
 *  - _adb-tls-connect._tcp  连接端口
 * 用系统 NsdManager 解析即可，无需额外依赖。
 */
class MdnsDiscovery(private val context: Context) {

    private val nsdManager: NsdManager? = context.getSystemService(NsdManager::class.java)
    private val wifiManager: WifiManager? = context.applicationContext.getSystemService(WifiManager::class.java)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val resolveQueue = Channel<Pair<NsdServiceInfo, Boolean>>(Channel.UNLIMITED)

    private val _services = MutableStateFlow<List<DiscoveredService>>(emptyList())
    val services = _services.asStateFlow()

    private val listeners = mutableListOf<NsdManager.DiscoveryListener>()
    private var multicastLock: WifiManager.MulticastLock? = null
    private var running = false
    private val resolving = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    init {
        scope.launch {
            for ((info, pairing) in resolveQueue) {
                resolve(info, pairing)
            }
        }
    }

    fun start() {
        val nsd = nsdManager ?: return
        if (running) return
        running = true
        _services.value = emptyList()
        acquireMulticast()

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
                    // 部分 ROM resolve 后拿不到 serviceType，这里把发现时用的类型一并带下去
                    if (info != null) resolveQueue.trySend(info to pairing)
                }

                override fun onServiceLost(info: NsdServiceInfo?) {
                    if (info == null) return
                    _services.value = _services.value.filterNot { it.name == info.serviceName }
                }
            }
            runCatching { nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener) }
            listeners += listener
        }
    }

    fun stop() {
        val nsd = nsdManager ?: return
        listeners.forEach { listener -> runCatching { nsd.stopServiceDiscovery(listener) } }
        listeners.clear()
        resolving.clear()
        running = false
        runCatching { multicastLock?.release() }
        multicastLock = null
    }

    fun shutdown() {
        stop()
        scope.cancel()
    }

    @Suppress("DEPRECATION")
    private suspend fun resolve(info: NsdServiceInfo, pairingHint: Boolean) {
        val nsd = nsdManager ?: return
        val key = "${info.serviceName}:${info.serviceType}"
        if (!running || key in resolving) return
        resolving += key

        val resolved = suspendCancellableCoroutine<NsdServiceInfo?> { continuation ->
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
        if (resolved == null) return

        val host = resolved.host?.hostAddress ?: return
        val service = DiscoveredService(
            name = resolved.serviceName ?: host,
            host = host,
            port = resolved.port,
            pairing = when {
                !resolved.serviceType.isNullOrBlank() -> resolved.serviceType.contains("pairing")
                else -> pairingHint
            }
        )

        val existing = _services.value
        _services.value = (existing.filterNot { it.name == service.name } + service)
            .sortedWith(compareByDescending<DiscoveredService> { it.pairing }.thenBy { it.name })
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
