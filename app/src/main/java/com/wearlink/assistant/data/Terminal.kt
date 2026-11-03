package com.wearlink.assistant.data

/**
 * 终端里的一条执行记录。
 *
 * [stdout] / [stderr] 是到目前为止的累计输出；命令执行期间会持续增长，
 * 结束后由 [exitCode] 与 [error] 表明结果。
 */
data class TerminalEntry(
    val id: Long,
    val command: String,
    val stdout: String = "",
    val stderr: String = "",
    val exitCode: Int? = null,
    val running: Boolean = true,
    val truncated: Boolean = false,
    val aborted: Boolean = false,
    val durationMs: Long = 0L,
    val error: String? = null,
    val startedAt: Long = System.currentTimeMillis()
) {
}
