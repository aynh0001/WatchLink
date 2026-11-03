package com.wearlink.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

/**
 * mDNS 报文解析测试。
 *
 * 这些用例都是手工构造的报文，模拟 Android adbd 在无线调试时真实广播的结构：
 * PTR（服务类型 → 实例名）+ SRV（实例名 → 主机名 + 端口）+ A（主机名 → IPv4）。
 */
class DnsSdTest {

    private class Builder {
        val out = ByteArrayOutputStream()

        fun u16(value: Int) {
            out.write((value shr 8) and 0xFF)
            out.write(value and 0xFF)
        }

        fun u32(value: Long) {
            u16(((value shr 16) and 0xFFFF).toInt())
            u16((value and 0xFFFF).toInt())
        }

        /** 写入域名，返回它在报文中的起始偏移（用于构造压缩指针）。 */
        fun name(value: String): Int {
            val start = out.size()
            value.trim('.').split('.').filter { it.isNotEmpty() }.forEach { part ->
                val bytes = part.toByteArray(Charsets.UTF_8)
                out.write(bytes.size)
                out.write(bytes)
            }
            out.write(0)
            return start
        }

        fun bytes(vararg values: Int) = values.forEach { out.write(it) }

        fun build(): ByteArray = out.toByteArray()
    }

    private fun header(b: Builder, answers: Int, additional: Int) {
        b.u16(0)          // ID
        b.u16(0x8400)     // 标准响应 + 权威
        b.u16(0)          // QDCOUNT
        b.u16(answers)    // ANCOUNT
        b.u16(0)          // NSCOUNT
        b.u16(additional) // ARCOUNT
    }

    @Test
    fun `解析 PTR SRV A 三段记录`() {
        val b = Builder()
        header(b, answers = 1, additional = 2)

        // PTR: _adb-tls-connect._tcp.local -> adb-R5CT1234-ABCDEF._adb-tls-connect._tcp.local
        b.name("_adb-tls-connect._tcp.local")
        b.u16(12); b.u16(1); b.u32(120)
        val ptrLengthAt = b.out.size()
        b.u16(0)
        val ptrStart = b.out.size()
        b.name("adb-R5CT1234-ABCDEF._adb-tls-connect._tcp.local")
        val ptrLength = b.out.size() - ptrStart
        val ptr = b.build()
        ptr[ptrLengthAt] = ((ptrLength shr 8) and 0xFF).toByte()
        ptr[ptrLengthAt + 1] = (ptrLength and 0xFF).toByte()

        // SRV: 实例名 -> Android-A1B2.local:39123
        val b2 = Builder()
        b2.out.write(ptr)
        b2.name("adb-R5CT1234-ABCDEF._adb-tls-connect._tcp.local")
        b2.u16(33); b2.u16(1); b2.u32(120)
        val srvLenAt = b2.out.size()
        b2.u16(0)
        val srvStart = b2.out.size()
        b2.u16(0); b2.u16(0); b2.u16(39123)
        val hostOffset = b2.name("Android-A1B2.local")
        val srvLen = b2.out.size() - srvStart
        val withSrv = b2.build()
        withSrv[srvLenAt] = ((srvLen shr 8) and 0xFF).toByte()
        withSrv[srvLenAt + 1] = (srvLen and 0xFF).toByte()

        // A: 用压缩指针指回主机名
        val b3 = Builder()
        b3.out.write(withSrv)
        b3.u16(0xC000 or hostOffset)   // name 指针
        b3.u16(1); b3.u16(1); b3.u32(120); b3.u16(4)
        b3.bytes(192, 168, 1, 23)
        val packet = b3.build()

        val parsed = DnsSd.parse(packet, packet.size)
        assertEquals(1, parsed.instances.size)
        assertEquals("adb-R5CT1234-ABCDEF", DnsSd.instanceLabel(parsed.instances[0].name))
        assertEquals("_adb-tls-connect._tcp.local", parsed.instances[0].type)

        val srv = parsed.srv["adb-r5ct1234-abcdef._adb-tls-connect._tcp.local"]
        assertEquals(39123, srv?.port)
        assertEquals("Android-A1B2.local", srv?.target)
        assertEquals("192.168.1.23", parsed.addresses["android-a1b2.local"])
    }

    @Test
    fun `畸形报文不崩溃`() {
        val cases = listOf(
            ByteArray(0),
            ByteArray(11),
            byteArrayOf(0, 0, 0x84.toByte(), 0, 0, 1, 0, 1, 0, 0, 0, 0),
            // 声称有 1 条记录但实际截断
            byteArrayOf(0, 0, 0x84.toByte(), 0, 0, 0, 0, 1, 0, 0, 0, 0, 0)
        )
        cases.forEach { data ->
            val parsed = DnsSd.parse(data, data.size)
            assertTrue(parsed.instances.isEmpty())
        }
    }

    @Test
    fun `buildQuery 包含两个服务类型`() {
        val query = DnsSd.buildQuery(
            listOf("_adb-tls-connect._tcp.local", "_adb-tls-pairing._tcp.local"),
            unicast = false
        )
        val text = String(query, Charsets.ISO_8859_1)
        assertTrue(text.contains("_adb-tls-connect"))
        assertTrue(text.contains("_adb-tls-pairing"))
        // QDCOUNT = 2
        assertEquals(2, ((query[4].toInt() and 0xFF) shl 8) or (query[5].toInt() and 0xFF))
        // 末位问题的 QCLASS 是 IN(1)，不是 QU
        assertEquals(1, query[query.size - 1].toInt() and 0xFF)
    }

    @Test
    fun `QU 模式下 QCLASS 最高位为 1`() {
        val query = DnsSd.buildQuery(listOf("_adb-tls-connect._tcp.local"), unicast = true)
        // QCLASS = 0x8001：高字节置 QU 位，低字节仍是 IN
        assertEquals(0x80, query[query.size - 2].toInt() and 0xFF)
        assertEquals(0x01, query[query.size - 1].toInt() and 0xFF)
    }

    @Test
    fun `实例名去掉服务后缀`() {
        assertEquals(
            "adb-R5CT1234-ABCDEF",
            DnsSd.instanceLabel("adb-R5CT1234-ABCDEF._adb-tls-connect._tcp.local")
        )
        assertEquals(
            "adb-R5CT1234-ABCDEF",
            DnsSd.instanceLabel("adb-R5CT1234-ABCDEF._adb-tls-pairing._tcp.local")
        )
    }
}
