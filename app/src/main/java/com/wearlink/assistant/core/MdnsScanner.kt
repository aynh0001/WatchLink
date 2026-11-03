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
 * 三个关键设计（都是为热点场景服务的）：
 *
 *  1. **每张网卡一个独立 socket，bind 到该网卡的地址**。只设 `networkInterface` 在多网卡下经常不生效，
 *     查询会从默认网络（蜂窝 / wlan0）发出去，热点里的手表永远收不到。绑定源地址后内核必定从那张网卡发。
 *  2. **查询全部带 QU 位**。QU 要求对端把应答单播回源 IP:源端口，于是不依赖 5353 绑定、
 *     也不依赖宿主的组播转发配置——只要报文能到手表，回复就一定能回到我们手上。
 *  3. **主动扫子网**。热点网段里逐个地址发单播查询，不再等手表自己广播。
 *     手表只在 adbd 重启时发 announce，这就是「必须重开配对页才扫得到」的原因。
 */
class MdnsScanner(private val onResult: (List<DiscoveredService>) -> Unit) {

    /** 一张网卡的收发通道。socket 绑定该网卡的源地址，保证出接口正确。 */
    private class Channel(
        val iface: NetworkInterface,
        val localIp: String,
        val prefix: Int,
        val hotspot: Boolean
    ) {
        @Volatile
        var socket: MulticastSocket? = null
        @Volatile
        var thread: Thread? = null
    }

    private val running = AtomicBoolean(false)
    private val lock = Any()

    /** 组播接收通道。bind(5353) 失败时降级为 null，此时只靠 QU 单播应答。 */
    private var rxSocket: MulticastSocket? = null
    private var rxThread: Thread? = null
    private var ticker: Thread? = null

    private val channels = Collections.synchronizedList(mutableListOf<Channel>())

    /** 已经加入组播组的网卡名。组播接收通道要靠它才能收到手表主动发出的 announce。 */
    private val joined = Collections.synchronizedSet(mutableSetOf<String>())

    private val instances = mutableMapOf<String, DnsSd.Instance>()

    /** 服务实例 → 发出该应答的源 IPv4。手表没带 A 记录时用它兜底。 */
    private val sources = mutableMapOf<String, String>()
    private val srvRecords = mutableMapOf<String, DnsSd.Srv>()
    private val addresses = mutableMapOf<String, String>()
    private val addressesV6 = mutableMapOf<String, String>()

    /** 用户点「重新扫描」时置位，让发送线程立刻做一轮完整扫描而不是等下一个周期。 */
    @Volatile
    private var forceScan = false

    val isRunning: Boolean get() = running.get()

    fun start() {
        synchronized(lock) {
            if (running.get()) return
            running.set(true)
            clearCache()
            openMulticastReceiver()
            startTicker()
        }
    }

    fun stop() {
        synchronized(lock) {
            running.set(false)
            runCatching { rxSocket?.close() }
            rxSocket = null
            rxThread?.interrupt()
            rxThread = null
            ticker?.interrupt()
            ticker = null
            joined.clear()
            closeChannels()
        }
    }

    fun clearCache() {
        synchronized(instances) {
            instances.clear()
            srvRecords.clear()
            addresses.clear()
            addressesV6.clear()
            sources.clear()
        }
    }

    /** 清缓存并立刻重扫（「重新扫描连接」按钮）。 */
    fun refresh() {
        clearCache()
        NetDiag.invalidate()
        forceScan = true
    }

    // ------------------------------------------------------------------ 组播接收

    /**
     * 尽力 bind 5353：能绑上就顺带收手表主动发出的组播 announce，
     * 绑不上（被系统 mdnsd 占用）也不影响——查询走 QU，应答会单播回来。
     */
    private fun openMulticastReceiver() {
        val socket = runCatching {
            MulticastSocket(null).apply {
                reuseAddress = true
                bind(InetSocketAddress(MDNS_PORT))
                soTimeout = 400
            }
        }.getOrNull() ?: return

        rxSocket = socket
        channels.toList().forEach { joinMulticast(socket, it.iface) }
        rxThread = Thread({
            val buffer = ByteArray(8192)
            while (running.get()) {
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                } catch (_: SocketTimeoutException) {
                    continue
                } catch (_: Exception) {
                    break
                }
                runCatching { onPacket(buffer, packet.length, packet.address) }
            }
        }, "watchlink-mdns-rx").apply {
            isDaemon = true
            start()
        }
    }

    // ------------------------------------------------------------------ 发送

    private fun startTicker() {
        ticker = Thread({
            var round = 0
            var waited = 0L
            while (running.get()) {
                syncChannels()

                // 首轮与之后每几轮做一次全子网扫描；其余轮次只发组播
                val fullScan = forceScan || round == 0 || round % 6 == 0
                forceScan = false
                runCatching { sendRound(fullScan) }
                round++

                val interval = if (round <= 3) 700L else 2500L
                waited = 0
                try {
                    while (running.get() && waited < interval && !forceScan) {
                        Thread.sleep(100)
                        waited += 100
                    }
                } catch (_: InterruptedException) {
                    break
                }
                if (!running.get()) break
            }
        }, "watchlink-mdns-tx").apply {
            isDaemon = true
            start()
        }
    }

    private fun sendRound(fullScan: Boolean) {
        // 每个服务类型单独一个包：有些 mDNS 实现只解析 question 段的第一条，
        // 把两个类型塞进一个包会让后一个永远查不到
        val unicastQueries = SERVICE_TYPES.map { DnsSd.buildQuery(listOf(it), unicast = true) }
        val groupQueries = SERVICE_TYPES.map { DnsSd.buildQuery(listOf(it), unicast = false) }
        val group = InetAddress.getByName(GROUP_ADDRESS)

        // 1) 每张网卡：组播 QU（应答单播回来）
        channels.toList().forEach { ch ->
            val socket = ch.socket ?: return@forEach
            unicastQueries.forEach { query ->
                runCatching { socket.send(DatagramPacket(query, query.size, group, MDNS_PORT)) }
            }
        }

        // 2) 组播接收通道再发一份普通查询，接住不支持 QU 的老实现
        val rx = rxSocket
        if (rx != null) {
            channels.toList().forEach { ch ->
                groupQueries.forEach { query ->
                    runCatching {
                        rx.networkInterface = ch.iface
                        rx.send(DatagramPacket(query, query.size, group, MDNS_PORT))
                    }
                }
            }
        }

        // 3) 主动扫子网：热点里最可靠的一条路
        if (fullScan) {
            // 热点网卡排前面：手表基本都挂在热点上，先扫它能早半秒出结果
            channels.toList()
                .sortedByDescending { it.hotspot }
                .forEach { ch -> runCatching { scanSubnet(ch, unicastQueries) } }
        }
    }

    /** 对网段内每个地址发一条单播查询。254 个地址分批发，避免瞬时打爆热点。 */
    private fun scanSubnet(ch: Channel, queries: List<ByteArray>) {
        val socket = ch.socket ?: return
        if (socket.isClosed) return
        val hosts = NetDiag.hostsInSubnet(ch.localIp, ch.prefix)
        var failures = 0
        hosts.forEachIndexed { index, host ->
            if (!running.get() || socket.isClosed) return
            val address = runCatching { InetAddress.getByName(host) }.getOrNull()
                ?: return@forEachIndexed
            var sent = false
            queries.forEach { query ->
                if (runCatching {
                        socket.send(DatagramPacket(query, query.size, address, MDNS_PORT))
                    }.isSuccess
                ) sent = true
            }
            // 连续多个地址都发不出去，多半是这张网卡已经没了，别再空转两百多次
            failures = if (sent) 0 else failures + 1
            if (failures >= 8) return
            // 每 32 个地址让一下，别人家的热点不至于因为一次扫描卡顿
            if (index % 32 == 31) runCatching { Thread.sleep(6) }
        }
    }

    // ------------------------------------------------------------------ 网卡管理

    /** 枚举当前网卡，给新出现的建通道（先开 App 再开热点就是这种情况），消失的重建。 */
    private fun syncChannels() {
        // 关开热点时 ap0 会消失再出现，IP 往往还是 192.168.43.1。只比 IP 会把旧 socket 留下来，
        // 而它绑定的地址早就失效了，扫描会全部静默失败——所以必须看网卡本身还活着没。
        channels.toList().forEach { ch ->
            val alive = runCatching { ch.iface.isUp }.getOrDefault(false) &&
                ch.socket?.isClosed == false
            if (!alive) {
                channels.remove(ch)
                runCatching { ch.socket?.close() }
                ch.thread?.interrupt()
                joined.remove(ch.iface.name)
            }
        }

        val locals = NetDiag.localAddresses()
        val existing = channels.toList()
        locals.forEach { local ->
            if (existing.any { it.localIp == local.ip }) return@forEach
            createChannel(local)?.let { channels.add(it) }
        }
    }

    private fun createChannel(local: NetDiag.LocalAddress): Channel? {
        val iface = runCatching { NetworkInterface.getByName(local.iface) }.getOrNull() ?: return null
        val socket = runCatching {
            MulticastSocket(null).apply {
                reuseAddress = true
                // 绑定源地址：这样单播与组播都必定从这张网卡出去
                bind(InetSocketAddress(local.ip, 0))
                soTimeout = 800
                runCatching { networkInterface = iface }
            }
        }.getOrNull() ?: return null

        rxSocket?.let { joinMulticast(it, iface) }

        val channel = Channel(iface, local.ip, local.prefix, local.isHotspot)
        channel.socket = socket
        channel.thread = Thread({
            val buffer = ByteArray(8192)
            while (running.get() && channels.contains(channel)) {
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                } catch (_: SocketTimeoutException) {
                    continue
                } catch (_: Exception) {
                    break
                }
                runCatching { onPacket(buffer, packet.length, packet.address) }
            }
        }, "watchlink-mdns-${local.iface}").apply {
            isDaemon = true
            start()
        }
        return channel
    }

    /** 把网卡加进组播组；join 失败不影响 QU 单播这条路，所以静默忽略。 */
    private fun joinMulticast(target: MulticastSocket, iface: NetworkInterface) {
        if (!joined.add(iface.name)) return
        val ok = runCatching {
            target.joinGroup(InetSocketAddress(InetAddress.getByName(GROUP_ADDRESS), MDNS_PORT), iface)
        }.isSuccess
        // join 失败（网卡刚创建、还没起来）就撤掉标记，下一轮再试
        if (!ok) joined.remove(iface.name)
    }

    private fun closeChannels() {
        channels.toList().forEach { ch ->
            runCatching { ch.socket?.close() }
            ch.thread?.interrupt()
        }
        channels.clear()
    }

    // ------------------------------------------------------------------ 解析

    private fun onPacket(data: ByteArray, length: Int, source: java.net.InetAddress?) {
        val parsed = DnsSd.parse(data, length)
        if (parsed.instances.isEmpty() && parsed.srv.isEmpty() &&
            parsed.addresses.isEmpty() && parsed.addressesV6.isEmpty()
        ) return

        val sourceIp = (source as? java.net.Inet4Address)?.hostAddress
        val snapshot = synchronized(instances) {
            parsed.instances.forEach {
                instances[it.name.lowercase()] = it
                if (sourceIp != null) sources[it.name.lowercase()] = sourceIp
            }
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
            val key = instance.name.lowercase()
            val record = srvRecords[key] ?: return@forEach
            // 手表有时只回 SRV 不回 A（尤其在热点里被组播转单播的情况下），
            // 这时用「谁发的这个应答」当地址，一样能连上
            val host = ipv4Of(record.target) ?: sources[key] ?: return@forEach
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

        val SERVICE_TYPES = listOf(
            "_adb-tls-connect._tcp.local",
            "_adb-tls-pairing._tcp.local"
        )
    }
}
