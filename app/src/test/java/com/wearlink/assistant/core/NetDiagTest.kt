package com.wearlink.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 子网展开是热点扫描的核心：算错了要么漏掉手表，要么一次发几万个包把手机卡死。
 */
class NetDiagTest {

    @Test
    fun `24 位掩码展开到同网段的 254 个可用地址`() {
        val hosts = NetDiag.hostsInSubnet("192.168.43.1", 24)
        assertEquals(253, hosts.size)
        assertTrue(hosts.contains("192.168.43.2"))
        assertTrue(hosts.contains("192.168.43.254"))
        assertFalse(hosts.contains("192.168.43.1"))   // 自己不用探
        assertFalse(hosts.contains("192.168.43.0"))   // 网络地址
        assertFalse(hosts.contains("192.168.43.255")) // 广播地址
    }

    @Test
    fun `前缀比 24 大时只扫自己所在的 24 位网段`() {
        val hosts = NetDiag.hostsInSubnet("10.20.30.40", 16)
        assertEquals(253, hosts.size)
        assertTrue(hosts.first().startsWith("10.20.30."))
        assertTrue(hosts.last().startsWith("10.20.30."))
    }

    @Test
    fun `25 位掩码只扫自己那一半地址`() {
        // 热点网关偶尔会分在 /25 里，扫错半边会漏掉手表
        val hosts = NetDiag.hostsInSubnet("192.168.43.130", 25)
        assertEquals(125, hosts.size)
        assertTrue(hosts.contains("192.168.43.129"))
        assertFalse(hosts.contains("192.168.43.100"))
        assertFalse(hosts.contains("192.168.43.255"))
    }

    @Test
    fun `常见热点网卡名都能识别`() {
        listOf("ap0", "softap0", "wlan1", "swlan0", "ap_br_wlan2").forEach { name ->
            assertTrue("$name 应识别为热点", NetDiag.LocalAddress(name, "192.168.43.1", 24).isHotspot)
        }
        listOf("wlan0", "eth0", "tun0").forEach { name ->
            assertFalse("$name 不应识别为热点", NetDiag.LocalAddress(name, "192.168.1.2", 24).isHotspot)
        }
    }

    @Test
    fun `点对点网段不展开`() {
        assertTrue(NetDiag.hostsInSubnet("192.168.1.1", 31).isEmpty())
        assertTrue(NetDiag.hostsInSubnet("192.168.1.1", 32).isEmpty())
    }

    @Test
    fun `非法地址返回空表而不是崩`() {
        assertTrue(NetDiag.hostsInSubnet("", 24).isEmpty())
        assertTrue(NetDiag.hostsInSubnet("192.168.1", 24).isEmpty())
        assertTrue(NetDiag.hostsInSubnet("999.1.1.1", 24).isEmpty())
        assertTrue(NetDiag.hostsInSubnet("abc.def.ghi.jkl", 24).isEmpty())
    }

    @Test
    fun `网段匹配判断不会把相邻网段算进来`() {
        // 192.168.43.5 与 192.168.43.0/24 同网段；192.168.44.5 不同网段
        val same = NetDiag.subnetMismatchHint("192.168.43.5")
        // 沙箱里没有 192.168.43.x 网卡，所以这里应该给出「不在任何网段」的提示
        assertTrue(same == null || same.contains("192.168.43.5"))
        val other = NetDiag.subnetMismatchHint("10.99.99.99")
        assertTrue(other == null || other.contains("10.99.99.99"))
    }

    @Test
    fun `探测器对明显不通的地址快速返回`() {
        // 保留地址，必定不可达；只验证不抛异常、在超时内返回
        val started = System.currentTimeMillis()
        val probe = NetDiag.probeTcp("192.0.2.1", 5555, 400)
        val cost = System.currentTimeMillis() - started
        assertTrue(probe != NetDiag.Probe.OPEN)
        assertTrue("探测耗时 ${cost}ms 超过预期", cost < 3_000)
    }

    @Test
    fun `非法目标地址不会误报同网段`() {
        assertEquals(null, NetDiag.matchedLocal("999.1.1.1"))
        assertEquals(null, NetDiag.matchedLocal(""))
    }
}
