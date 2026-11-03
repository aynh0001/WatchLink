package com.wearlink.assistant.core

import com.wearlink.assistant.data.DiscoveredService
import java.net.DatagramPacket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 自己实现的 mDNS 扫描器（UDP 5353）。
 *
 * 相比 NsdManager 的优势：能显式绑定到每一张网卡，包括手机开热点后出现的 ap0 / softap0，
 * 因此「手表连手机热点」这种没有 Wi-Fi STA 连接、或者 AP 与 STA 不同网段的场景也能发现设备。
 *
 * 只做发现，不做注册。
 */
class MdnsScanner(private val onResult: (List<DiscoveredService>) -> Unit) {

    private val running = AtomicBoolean(false)
    private val lock = Any()

    private var socket: MulticastSocket? = null
    private var receiveThread: Thread? = null
    private var sendThread: Thread? = null

    private val instances = mutableMapOf<String, DnsSd.Instance>()
    private val srvRecords = mutableMapOf<String, DnsSd.Srv>()
    private val addresses = mutableMapOf<String, String>()
    private val addressesV6 = mutableMapOf<String, String>()

    private val joined: MutableList<NetworkInterface> = java.util.Collections.synchronizedList(mutableListOf())

    val isRunning: Boolean get() = running.get()

    fun start() {
        synchronized(lock) {
            if (running.get()) return
            val udp = openSocket() ?: return
            socket = udp
            running.set(true)
            clearCache()
            startReceiver(udp)
            startSender(udp)
        }
    }

    fun stop() {
        synchronized(lock) {
            running.set(false)
            runCatching { socket?.close() }
            socket = null
            receiveThread?.interrupt()
            sendThread?.interrupt()
            receiveThread = null
            sendThread = null
            joined.clear()
        }
    }

    fun clearCache() {
        synchronized(instances) {
            instances.clear()
            srvRecords.clear()
            addresses.clear()
            addressesV6.clear()
        }
    }

    // ------------------------------------------------------------------ 套接字

    /**
     * 优先绑定 5353（标准 mDNS 端口，能收到组播应答）；
     * 若被系统的 mDNS 守护进程独占，则退化为随机端口 + QU 单播应答。
     */
    private fun openSocket(): MulticastSocket? = runCatching {
        val standard = MulticastSocket(null).apply {
            reuseAddress = true
            bind(InetSocketAddress(5353))
            soTimeout = 1000
            joinAllInterfaces(this)
        }
        unicastMode = false
        standard
    }.getOrElse {
        runCatching {
            val fallback = MulticastSocket(null).apply {
                reuseAddress = true
                bind(InetSocketAddress(0))
                soTimeout = 1000
            }
            unicastMode = true
            fallback
        }.getOrNull()
    }

    @Volatile
    private var unicastMode = false

    private fun joinAllInterfaces(target: MulticastSocket) {
        joined.clear()
        joined.addAll(activeInterfaces())
        val group = InetAddress.getByName(GROUP_ADDRESS)
        joined.toList().forEach { iface ->
            runCatching {
                target.joinGroup(InetSocketAddress(group, MDNS_PORT), iface)
            }
        }
    }

    /** 运行中新增的网卡（手机刚打开热点时的 ap0）要补 join，否则收不到组播应答。 */
    private fun joinNewInterfaces(target: MulticastSocket) {
        val group = InetAddress.getByName(GROUP_ADDRESS)
        val current = activeInterfaces()
        val fresh = current.filter { candidate ->
            joined.none { it.name == candidate.name }
        }
        fresh.forEach { iface ->
            runCatching {
                target.joinGroup(InetSocketAddress(group, MDNS_PORT), iface)
                joined.add(iface)
            }
        }
        // 已经消失的网卡从列表里剔除，避免反复对它发查询
        val names = current.map { it.name }.toSet()
        runCatching { joined.removeAll { it.name !in names } }
    }

    /** 所有可用的多播网卡：Wi-Fi、热点、以太网，排除回环与蜂窝。 */
    private fun activeInterfaces(): List<NetworkInterface> = runCatching {
        Collections.list(NetworkInterface.getNetworkInterfaces())
            .filter { iface ->
                runCatching {
                    iface.isUp && iface.supportsMulticast() && !iface.isLoopback &&
                        iface.inetAddresses.toList().any { it is java.net.Inet4Address }
                }.getOrDefault(false)
            }
            .filterNot { it.name.startsWith("rmnet") || it.name.startsWith("ccmni") }
    }.getOrDefault(emptyList())

    // ------------------------------------------------------------------ 收发

    private fun startReceiver(target: MulticastSocket) {
        receiveThread = Thread({
            val buffer = ByteArray(8192)
            while (running.get()) {
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    target.receive(packet)
                } catch (_: SocketTimeoutException) {
                    continue
                } catch (_: Exception) {
                    break
                }
                runCatching { onPacket(buffer, packet.length) }
            }
        }, "watchlink-mdns-rx").apply {
            isDaemon = true
            start()
        }
    }

    private fun startSender(target: MulticastSocket) {
        sendThread = Thread({
            val group = InetAddress.getByName(GROUP_ADDRESS)
            val query = DnsSd.buildQuery(
                listOf("_adb-tls-connect._tcp.local", "_adb-tls-pairing._tcp.local"),
                unicast = unicastMode
            )
            val packet = DatagramPacket(query, query.size, group, MDNS_PORT)
            var round = 0
            while (running.get()) {
                // 热点是运行中才出现的，每几轮补一次新网卡
                if (round % 5 == 0) runCatching { joinNewInterfaces(target) }
                val interfaces = joined.toList()
                if (interfaces.isEmpty()) {
                    runCatching { target.send(packet) }
                } else {
                    interfaces.forEach { iface ->
                        runCatching {
                            target.networkInterface = iface
                            target.send(packet)
                        }
                    }
                }
                round++
                try {
                    // 前几轮密一点，尽快出结果；之后降频保活
                    Thread.sleep(if (round <= 4) 800L else 3000L)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }, "watchlink-mdns-tx").apply {
            isDaemon = true
            start()
        }
    }

    // ------------------------------------------------------------------ 解析

    private fun onPacket(data: ByteArray, length: Int) {
        val parsed = DnsSd.parse(data, length)
        if (parsed.instances.isEmpty() && parsed.srv.isEmpty() &&
            parsed.addresses.isEmpty() && parsed.addressesV6.isEmpty()
        ) return

        val snapshot = synchronized(instances) {
            parsed.instances.forEach { instances[it.name.lowercase()] = it }
            srvRecords.putAll(parsed.srv)
            addresses.putAll(parsed.addresses)
            addressesV6.putAll(parsed.addressesV6)
            resolveAll()
        }
        if (snapshot.isNotEmpty()) onResult(snapshot)
    }

    private fun resolveAll(): List<DiscoveredService> {
        val result = mutableListOf<DiscoveredService>()
        instances.values.forEach { instance ->
            val record = srvRecords[instance.name.lowercase()] ?: return@forEach
            val host = ipv4Of(record.target) ?: return@forEach
            result += DiscoveredService(
                name = DnsSd.instanceLabel(instance.name),
                host = host,
                port = record.port,
                pairing = instance.type.contains("pairing")
            )
        }
        return result
            .filter { it.port in 1..65535 }
            .distinctBy { "${it.host}:${it.port}" }
            .sortedWith(compareByDescending<DiscoveredService> { it.pairing }.thenBy { it.name })
    }

    /**
     * 优先用 IPv4：手表的 IPv6 多为 fe80:: 链路本地地址，没有 zone id 根本连不上，
     * 而 DNS-SD 响应往往同时带 A 和 AAAA，谁后到就把谁写进缓存，不区分会连到不可达地址。
     */
    private fun ipv4Of(target: String): String? {
        val key = target.lowercase()
        addresses[key]?.let { return it }
        val v6 = addressesV6[key] ?: return null
        return if (v6.startsWith("fe80", ignoreCase = true)) null else v6
    }

    private companion object {
        const val GROUP_ADDRESS = "224.0.0.251"
        const val MDNS_PORT = 5353
    }
}
