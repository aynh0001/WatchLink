package com.wearlink.assistant.data

/** 用户在终端里输入的内容经 [ShellInput.normalize] 处理后的结果。 */
sealed interface ShellInputResult {
    data class Run(val command: String) : ShellInputResult
    data class Reject(val message: String) : ShellInputResult
}

/**
 * 终端只执行 `adb shell` 之后的命令部分。
 *
 * 单独抽成纯函数，方便做单元测试，也避免 ViewModel 里堆一堆字符串判断。
 */
object ShellInput {

    const val MAX_LENGTH = 400

    fun normalize(raw: String): ShellInputResult {
        var cmd = raw.trim()
        if (cmd.isEmpty()) return ShellInputResult.Reject("请输入要执行的命令")

        // 用户直接把整条 "adb install xxx.apk" 粘进来时，明确告诉他去对应页面
        val hostCommand = cmd == "adb" || (cmd.startsWith("adb ") && !cmd.startsWith("adb shell"))
        if (hostCommand) {
            return ShellInputResult.Reject(
                "这里执行的是 adb shell 命令；adb install / push 等主机命令请用「应用库」「应用管理」"
            )
        }

        when {
            cmd == "adb shell" || cmd == "shell" -> return ShellInputResult.Reject("请输入要执行的命令")
            cmd.startsWith("adb shell ") -> cmd = cmd.removePrefix("adb shell ").trim()
            cmd.startsWith("shell ") -> cmd = cmd.removePrefix("shell ").trim()
        }

        if (cmd.isEmpty()) return ShellInputResult.Reject("请输入要执行的命令")
        if (cmd.length > MAX_LENGTH) {
            return ShellInputResult.Reject("命令太长，请精简到 $MAX_LENGTH 个字符以内")
        }
        return ShellInputResult.Run(cmd)
    }
}
