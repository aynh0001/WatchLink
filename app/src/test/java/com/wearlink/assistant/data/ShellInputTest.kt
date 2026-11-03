package com.wearlink.assistant.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellInputTest {

    private fun run(raw: String): String {
        val result = ShellInput.normalize(raw)
        assertTrue("期望可执行，实际被拒绝：$result", result is ShellInputResult.Run)
        return (result as ShellInputResult.Run).command
    }

    private fun reject(raw: String): String {
        val result = ShellInput.normalize(raw)
        assertTrue("期望被拒绝，实际可执行：$result", result is ShellInputResult.Reject)
        return (result as ShellInputResult.Reject).message
    }

    @Test
    fun `普通命令原样执行`() {
        assertEquals("ls", run("ls"))
        assertEquals("pm list packages -3", run("  pm list packages -3  "))
        assertEquals("dumpsys battery", run("dumpsys battery"))
    }

    @Test
    fun `去掉多余的 adb shell 前缀`() {
        assertEquals("ls -l /sdcard", run("adb shell ls -l /sdcard"))
        assertEquals("getprop ro.product.model", run("shell getprop ro.product.model"))
    }

    @Test
    fun `主机侧命令给出指引而不是发送到手表`() {
        assertTrue(reject("adb install app.apk").contains("adb shell"))
        assertTrue(reject("adb push a.apk /sdcard/").contains("adb shell"))
        assertTrue(reject("adb").contains("adb shell"))
    }

    @Test
    fun `空命令被拒绝`() {
        reject("")
        reject("   ")
        reject("adb shell")
        reject("shell")
    }

    @Test
    fun `长度上限`() {
        val ok = "a".repeat(ShellInput.MAX_LENGTH)
        assertEquals(ok, run(ok))
        val tooLong = "a".repeat(ShellInput.MAX_LENGTH + 1)
        assertTrue(reject(tooLong).contains("太长"))
    }
}
