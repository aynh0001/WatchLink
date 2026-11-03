package com.wearlink.assistant.data

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class CommandGuardTest {

    @Test
    fun `读取类命令不弹确认`() {
        assertNull(CommandGuard.check("pm list packages -3"))
        assertNull(CommandGuard.check("dumpsys battery"))
        assertNull(CommandGuard.check("getprop ro.product.model"))
        assertNull(CommandGuard.check("df -h /data"))
        assertNull(CommandGuard.check("wm size"))
        assertNull(CommandGuard.check("wm density"))
        assertNull(CommandGuard.check("settings get system screen_brightness"))
        assertNull(CommandGuard.check("am start -n com.example/.Main"))
    }

    @Test
    fun `破坏性命令需要确认`() {
        assertNotNull(CommandGuard.check("reboot"))
        assertNotNull(CommandGuard.check("shutdown -h now"))
        assertNotNull(CommandGuard.check("rm -rf /data/local/tmp/wl"))
        assertNotNull(CommandGuard.check("dd if=/dev/zero of=/dev/block/boot"))
        assertNotNull(CommandGuard.check("mkfs.ext4 /dev/block/sda1"))
        assertNotNull(CommandGuard.check("pm clear com.example.app"))
        assertNotNull(CommandGuard.check("pm uninstall --user 0 com.example.app"))
        assertNotNull(CommandGuard.check("settings put system screen_brightness 200"))
        assertNotNull(CommandGuard.check("wm size 480x480"))
        assertNotNull(CommandGuard.check("stop"))
    }

    @Test
    fun `只读的 rm 不带递归参数不误报`() {
        assertNull(CommandGuard.check("rm /data/local/tmp/wl_screenshot.png"))
    }
}
