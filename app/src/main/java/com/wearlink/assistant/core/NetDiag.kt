package com.wearlink.assistant.core

import java.io.IOException
import java.net.ConnectException
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.NoRouteToHostException
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.Collections

/**
 * 本机网络环境诊断。
 *
 * 手机开热点时最容易踩的两个坑，都靠这里判断：
 *  1. 手表报的 IP 还是上一张 Wi-Fi 的网段（热点网段换了，直连必然超时）；
 *  2. 热点接口（ap0 / softap0 / wlan1）不是默认网络，连接时容易被系统路由绕开。
 */
object NetDiag {

    /** 一张可用网卡上的 IPv4 地址。 */
    data class LocalAddress(
        val iface: String,
        val ip: String,
        val prefix: Int
    ) {
        /**
         * 热点网卡在不同 ROM 上叫法差别很大：ap0 / softap0 / wlan1 / swlan0 / ap_br_wlan2。
         * 这个标记只用于「优先扫它」和提示文案，判断错了不影响功能。
         */
        val isHotspot: Boolean
            get() = iface.startsWith("ap") || iface.contains("softap") ||
                iface.startsWith("swlan") || iface.startsWith("wlan1")
    }

    // 发现回调一秒能触发好几次，网卡枚举有系统调用开销，缓存两秒足够
    @Volatile
    private var cachedAt = 0L
    @Volatile
    private var cached: List<LocalAddress> = emptyList()

    /** 强制丢弃网卡缓存（刚开/关热点、点「重新扫描」时用）。 */
    fun invalidate() {
        cachedAt = 0L
        cached = emptyList()
    }

    /** 当前所有非回环、非蜂窝的 IPv4 地址。 */
    fun localAddresses(): List<LocalAddress> {
        val now = System.currentTimeMillis()
        if (now - cachedAt < 2_000) return cached
        val fresh = enumerateAddresses()
        cached = fresh
        cachedAt = now
        return fresh
    }

    private fun enumerateAddresses(): List<LocalAddress> = runCatching {
        Collections.list(NetworkInterface.getNetworkInterfaces())
            .filter { it.isUp && !it.isLoopback }
            // 蜂窝与 VPN 虚拟网卡都排除：前者扫了没意义，后者会把一个 10.x 的假网段
            // 加进扫描列表，白白多发几百个包，还可能把 VPN 里的地址当成手表
            .filterNot {
                it.name.startsWith("rmnet") || it.name.startsWith("ccmni") ||
                    it.name.startsWith("tun") || it.name.startsWith("ppp") ||
                    it.name.startsWith("ipsec")
            }
            .flatMap { iface ->
                (iface.interfaceAddresses ?: emptyList()).mapNotNull { info ->
                    val addr = info.address
                    if (addr !is Inet4Address || addr.isLoopbackAddress) return@mapNotNull null
                    val host = addr.hostAddress ?: return@mapNotNull null
                    LocalAddress(iface.name, host, info.networkPrefixLength.toInt())
                }
            }
            .filter { it.prefix in 1..30 }
            // 169.254 是链路本地地址，说明这台网卡根本没拿到 DHCP，扫了也没用
            .filterNot { it.ip.startsWith("169.254.") }
    }.getOrDefault(emptyList())

    /**
     * 目标 IP 是否落在本机某张网卡的子网里。
     * 返回 null 表示不在任何直连网段——这种情况下 TCP 一定连不通，需要用户改 IP。
     */
    fun matchedLocal(targetIp: String): LocalAddress? {
        val target = toInt(targetIp) ?: return null
        return localAddresses().firstOrNull { local ->
            val self = toInt(local.ip) ?: return@firstOrNull false
            val mask = maskOf(local.prefix)
            (target and mask) == (self and mask)
        }
    }

    /** 把本机网段拼成一行，用于错误提示（例如 `wlan0 192.168.1.7/24`）。 */
    fun subnetSummary(): String {
        val list = localAddresses()
        if (list.isEmpty()) return "本机没有可用的局域网地址"
        return list.joinToString("、") { "${it.iface} ${it.ip}/${it.prefix}" }
    }

    /** 当目标 IP 不在任何直连网段时，给出能直接照做的提示；在同一网段则返回 null。 */
    fun subnetMismatchHint(targetIp: String): String? {
        if (targetIp.isBlank()) return null
        val target = toInt(targetIp) ?: return "IP 格式不对，应该是 192.168.x.x 这样的地址"
        val locals = localAddresses()
        if (locals.isEmpty()) {
            return "手机当前没有局域网地址。请打开 Wi-Fi 或热点后再试"
        }
        val hit = locals.firstOrNull {
            val self = toInt(it.ip) ?: return@firstOrNull false
            (target and maskOf(it.prefix)) == (self and maskOf(it.prefix))
        }
        if (hit != null) return null
        return "手表地址 $targetIp 不在手机的任何网段（本机：${subnetSummary()}）。" +
            "手表显示的可能是旧 Wi-Fi 的地址——请让手表连上手机热点后，看它「无线调试」里刷新的 IP"
    }

    // ------------------------------------------------------------------ TCP 预检

    enum class Probe { OPEN, REFUSED, TIMEOUT, UNREACHABLE, BLOCKED, ERROR }

    /**
     * 连接端口是否真的有服务在听。
     *
     * Kadb 的 `pair()` 用无超时的 `Socket(host, port)`，网络不通时会卡到系统 SYN 重试耗尽（2 分钟），
     * 表现就是界面一直转圈。先用短超时探一次，不通就立刻给出结论。
     */
    fun probeTcp(ip: String, port: Int, timeoutMs: Int = 1500): Probe {
        if (ip.isBlank() || port !in 1..65535) return Probe.ERROR
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(ip, port), timeoutMs)
                Probe.OPEN
            }
        } catch (_: SocketTimeoutException) {
            Probe.TIMEOUT
        } catch (e: ConnectException) {
            // Linux 上 ECONNREFUSED 与 ENETUNREACH 都可能映射到 ConnectException，看 message 区分
            if (e.message?.contains("unreachable", true) == true) Probe.UNREACHABLE else Probe.REFUSED
        } catch (_: NoRouteToHostException) {
            Probe.UNREACHABLE
        } catch (_: SecurityException) {
            // Android 16+ 没给「本地网络」权限时，socket 会直接抛 SecurityException
            Probe.BLOCKED
        } catch (e: IOException) {
            val msg = e.message.orEmpty()
            if (msg.contains("EPERM") || msg.contains("EACCES")) Probe.BLOCKED else Probe.ERROR
        }
    }

    /** 探活结果翻译成用户能理解的一句话。 */
    fun describeProbe(probe: Probe, ip: String, port: Int): String = when (probe) {
        Probe.OPEN -> "端口可达"
        Probe.REFUSED ->
            "手表在 $ip 上拒绝连接（端口 $port 没有服务）。多半是无线调试被关掉或端口变了，" +
                "请回到手表「无线调试」页面看最新端口"
        Probe.TIMEOUT, Probe.UNREACHABLE -> {
            val hint = subnetMismatchHint(ip)
            if (hint != null) {
                hint
            } else {
                "$ip:$port 连不上（超时）。手机和手表在同一网段，但握手无响应：" +
                    "请确认手表「无线调试」仍开着，并关掉手机的 VPN / 私人 DNS 后重试"
            }
        }
        Probe.BLOCKED ->
            "系统拦截了本地网络访问。请在弹窗里选择「允许」，或到 设置 → 应用 → 腕联 → 权限 " +
                "里开启「本地网络」后重试"
        Probe.ERROR -> "无法连接到 $ip:$port，请检查 IP 与端口是否填写正确"
    }

    // ------------------------------------------------------------------ 内部

    private fun toInt(ip: String): Int? {
        val parts = ip.trim().split('.')
        if (parts.size != 4) return null
        var value = 0
        parts.forEach { part ->
            val n = part.toIntOrNull() ?: return null
            if (n !in 0..255) return null
            value = (value shl 8) or n
        }
        return value
    }

    private fun maskOf(prefix: Int): Int =
        if (prefix <= 0) 0 else if (prefix >= 32) -1 else (-1 shl (32 - prefix))

    /** 供扫描器使用：把目标网段展开成可探测的主机地址（最多一个 /24）。 */
    fun hostsInSubnet(selfIp: String, prefix: Int): List<String> {
        val self = toInt(selfIp) ?: return emptyList()
        // 前缀比 /24 大（比如 /16 的办公网）时只扫自己所在的 /24，避免一次发几万个包
        val effective = maxOf(prefix, 24)
        val network = self and maskOf(effective)
        if (effective >= 31) return emptyList()
        val size = 1 shl (32 - effective)
        val result = ArrayList<String>(maxOf(0, size - 2))
        for (i in 1 until size - 1) {
            val candidate = network + i
            if (candidate == self) continue
            result += "${(candidate ushr 24) and 0xFF}.${(candidate ushr 16) and 0xFF}." +
                "${(candidate ushr 8) and 0xFF}.${candidate and 0xFF}"
        }
        return result
    }

    /** 本机是否有热点网卡（用于提示用户「先开热点」时判断状态）。 */
    fun hasHotspotInterface(): Boolean = localAddresses().any { it.isHotspot }
}
