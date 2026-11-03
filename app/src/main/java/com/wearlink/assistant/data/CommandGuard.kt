package com.wearlink.assistant.data

/**
 * 危险命令识别。
 *
 * 终端本质上是「以 shell 身份在手表上执行任意命令」，做不到真正的权限隔离，
 * 所以只在执行前对会改系统状态、删数据、重启设备的命令给出一次明确确认。
 */
object CommandGuard {

    data class Risk(val title: String, val detail: String)

    private data class Rule(
        val pattern: Regex,
        val title: String,
        val detail: String
    )

    private val rules = listOf(
        Rule(
            Regex("""\b(reboot|shutdown|poweroff)\b"""),
            "重启或关机",
            "手机会立即失去调试连接，手表重启期间需要重新开启无线调试。"
        ),
        Rule(
            Regex("""\brm\s+(-[a-z]*[rf][a-z]*\s+)+"""),
            "递归删除文件",
            "删除后无法恢复，写错路径可能让应用甚至系统无法启动。"
        ),
        Rule(
            // 注意 dd 的写法不能带结尾的 \b：`dd if=` 后面紧跟 / 时不存在单词边界
            Regex("""\b(mkfs|mke2fs)\b|\bdd\s+if=|^\s*format\s"""),
            "格式化或写入磁盘",
            "会直接破坏分区数据，极可能让手表变砖。"
        ),
        Rule(
            Regex("""\bpm\s+(uninstall|clear|disable|disable-user)\b"""),
            "卸载 / 清数据 / 停用应用",
            "应用数据会被删除或应用被隐藏，系统应用可能导致手表功能异常。"
        ),
        Rule(
            // 只有带参数的 wm size / wm density 才是修改，裸命令是只读查询，不该吓人
            Regex("""\bsettings\s+(put|delete)\b|\bwm\s+(size|density)\s+\S"""),
            "修改系统设置",
            "分辨率、密度等参数改错后界面可能无法正常显示，需要命令行改回来。"
        ),
        Rule(
            Regex("""^\s*(stop|start)\s*$"""),
            "启停系统框架",
            "会重启 Android 框架，手表黑屏数十秒，调试连接会中断。"
        ),
        Rule(
            Regex("""\b(svc\s+power|am\s+force-stop\s+android)\b"""),
            "强制改变电源 / 系统状态",
            "可能导致手表直接休眠或系统服务异常。"
        )
    )

    fun check(command: String): Risk? {
        val text = command.trim().lowercase()
        if (text.isEmpty()) return null
        val hit = rules.firstOrNull { it.pattern.containsMatchIn(text) } ?: return null
        return Risk(hit.title, hit.detail)
    }
}
