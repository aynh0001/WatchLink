package com.wearlink.assistant.core

import java.io.ByteArrayOutputStream
import java.net.InetAddress

/**
 * 最小可用的 DNS-SD（mDNS）报文编解码。
 *
 * 之所以不用系统的 [android.net.nsd.NsdManager]：它只能把 mDNS 绑在默认网络（Wi-Fi STA）上，
 * 手机开热点时手表挂在 ap0 网段，系统发现服务完全收不到报文。这里自己收发 UDP 5353，
 * 可以指定任意网卡，热点场景同样能工作。
 *
 * 只实现发现手表需要的部分：PTR / SRV / A / AAAA。
 */
internal object DnsSd {

    private const val TYPE_A = 1
    private const val TYPE_PTR = 12
    private const val TYPE_AAAA = 28
    private const val TYPE_SRV = 33

    /** 一个服务实例（对应一条 PTR）。 */
    data class Instance(val name: String, val type: String)

    data class Srv(val target: String, val port: Int)

    /** 一个响应包被拆开后的三类信息，调用方自行跨包累积。 */
    data class Packet(
        val instances: List<Instance> = emptyList(),
        val srv: Map<String, Srv> = emptyMap(),
        /** 主机名（小写，不含结尾点）→ IPv4 */
        val addresses: Map<String, String> = emptyMap(),
        /** 主机名 → IPv6。仅在没有 IPv4 时兜底使用：手表的 fe80:: 链路本地地址带不了 zone id，连不通。 */
        val addressesV6: Map<String, String> = emptyMap()
    )

    /** 构造 PTR 查询。unicast = true 时置 QU 位，要求对端单播应答（用于 5353 端口被占用时的降级模式）。 */
    fun buildQuery(types: List<String>, unicast: Boolean): ByteArray {
        val out = ByteArrayOutputStream(256)
        out.write(byteArrayOf(0, 0))                 // ID
        out.write(byteArrayOf(0, 0))                 // Flags: 标准查询
        out.write(u16(types.size))                   // QDCOUNT
        out.write(byteArrayOf(0, 0, 0, 0, 0, 0))     // AN / NS / AR
        types.forEach { type ->
            writeName(out, type)
            out.write(u16(TYPE_PTR))
            out.write(u16(if (unicast) 0x8001 else 0x0001))
        }
        return out.toByteArray()
    }

    fun parse(data: ByteArray, length: Int): Packet {
        if (length < 12) return Packet()
        val instances = mutableListOf<Instance>()
        val srv = mutableMapOf<String, Srv>()
        val addresses = mutableMapOf<String, String>()
        val addressesV6 = mutableMapOf<String, String>()

        val qd = u16(data, 4)
        val answers = u16(data, 6)
        val authorities = u16(data, 8)
        val additional = u16(data, 10)
        // 正常响应只有个位数记录；数量异常大的包一律当畸形丢掉，避免空转几十万次
        val total = answers + authorities + additional
        if (qd > 32 || total > 256) return Packet()

        var pos = 12

        for (i in 0 until qd) {
            if (pos >= length) return Packet(instances, srv, addresses, addressesV6)
            pos = readName(data, pos, length).second + 4
        }
        for (i in 0 until total) {
            if (pos >= length) break
            val (rawName, afterName) = readName(data, pos, length)
            pos = afterName
            if (pos + 10 > length) break
            val type = u16(data, pos)
            val rdLength = u16(data, pos + 8)
            pos += 10
            if (rdLength < 0 || pos + rdLength > length) break

            when (type) {
                TYPE_PTR -> {
                    val (target, _) = readName(data, pos, length)
                    if (target.isNotBlank()) instances += Instance(target, rawName)
                }
                TYPE_SRV -> if (rdLength >= 7) {
                    val port = u16(data, pos + 4)
                    val (target, _) = readName(data, pos + 6, length)
                    srv[rawName.lowercase()] = Srv(target, port)
                }
                TYPE_A -> if (rdLength == 4) {
                    val ip = "${data[pos].toInt() and 0xFF}.${data[pos + 1].toInt() and 0xFF}." +
                        "${data[pos + 2].toInt() and 0xFF}.${data[pos + 3].toInt() and 0xFF}"
                    addresses[rawName.lowercase()] = ip
                }
                TYPE_AAAA -> if (rdLength == 16) {
                    val bytes = data.copyOfRange(pos, pos + 16)
                    runCatching { InetAddress.getByAddress(bytes).hostAddress }
                        .getOrNull()?.trimStart('/')?.let { addressesV6[rawName.lowercase()] = it }
                }
            }
            pos += rdLength
        }
        return Packet(instances, srv, addresses, addressesV6)
    }

    /** 把 `adb-R5CT1234-ABCDEF._adb-tls-connect._tcp.local` 还原成可读的设备标识。 */
    fun instanceLabel(fqdn: String): String {
        val first = fqdn.substringBefore("._")
        return if (first.isNotBlank()) first else fqdn
    }

    fun serviceType(fqdn: String): String = when {
        fqdn.contains("_adb-tls-pairing") -> "_adb-tls-pairing._tcp"
        fqdn.contains("_adb-tls-connect") -> "_adb-tls-connect._tcp"
        else -> fqdn.substringAfter('_', "_").let { "_$it" }
    }

    // ------------------------------------------------------------------ 基础读写

    private fun u16(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 0xFF) shl 8) or (data[offset + 1].toInt() and 0xFF)

    private fun u16(value: Int): ByteArray = byteArrayOf((value shr 8).toByte(), value.toByte())

    private fun writeName(out: ByteArrayOutputStream, name: String) {
        name.trim('.').split('.').filter { it.isNotEmpty() }.forEach { part ->
            val bytes = part.toByteArray(Charsets.UTF_8)
            out.write(bytes.size and 0x3F)
            out.write(bytes)
        }
        out.write(0)
    }

    /**
     * 读一个域名，支持压缩指针。
     * 返回「域名」与「当前记录在原报文中的下一个字节位置」。
     */
    private fun readName(data: ByteArray, start: Int, length: Int): Pair<String, Int> {
        val sb = StringBuilder()
        var pos = start
        var next = -1
        var jumps = 0
        while (pos in 0 until length) {
            val len = data[pos].toInt() and 0xFF
            if (len == 0) {
                pos += 1
                if (next < 0) next = pos
                break
            }
            if (len and 0xC0 == 0xC0) {
                if (pos + 1 >= length) break
                val pointer = ((len and 0x3F) shl 8) or (data[pos + 1].toInt() and 0xFF)
                if (next < 0) next = pos + 2
                if (pointer >= length || ++jumps > 16) break
                pos = pointer
                continue
            }
            if (pos + 1 + len > length) break
            if (sb.isNotEmpty()) sb.append('.')
            sb.append(String(data, pos + 1, len, Charsets.UTF_8))
            pos += 1 + len
        }
        return sb.toString() to (if (next >= 0) next else pos)
    }
}
