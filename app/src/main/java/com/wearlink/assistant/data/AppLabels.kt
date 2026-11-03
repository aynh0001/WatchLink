package com.wearlink.assistant.data

/**
 * 手表应用名解析。
 *
 * Wear OS 上没有可直接批量读取应用显示名的接口（pm 只给包名），逐个 dumpsys 会明显拖慢列表；
 * 这里采用「常见包名映射 + 包名人性化」的策略，保证列表秒开。
 */
object AppLabels {

    private val known: Map<String, String> = mapOf(
        "com.google.android.wearable.app" to "Wear OS",
        "com.google.android.wearable.healthservices" to "健康服务",
        "com.google.android.apps.wearable.phone" to "手表配对",
        "com.google.android.deskclock" to "时钟",
        "com.google.android.apps.maps" to "地图",
        "com.google.android.gm" to "Gmail",
        "com.google.android.calendar" to "日历",
        "com.google.android.keep" to "Keep 笔记",
        "com.google.android.apps.messaging" to "信息",
        "com.google.android.contacts" to "通讯录",
        "com.google.android.apps.walletnfcrel" to "Google 钱包",
        "com.google.android.youtube" to "YouTube",
        "com.google.android.apps.youtube.music" to "YouTube Music",
        "com.spotify.music" to "Spotify",
        "com.samsung.android.app.shealth" to "三星健康",
        "com.samsung.android.app.watchmanager" to "Galaxy Wearable",
        "com.samsung.android.wearable.settings" to "三星设置",
        "com.samsung.android.app.alarm" to "闹钟",
        "com.samsung.android.app.reminder" to "提醒",
        "com.samsung.android.messaging" to "三星信息",
        "com.samsung.android.watch.calculator" to "计算器",
        "com.samsung.android.watch.timer" to "计时器",
        "com.samsung.android.watch.stopwatch" to "秒表",
        "com.samsung.android.watch.weather" to "天气",
        "com.samsung.android.watch.findmyphone" to "寻找手机",
        "com.samsung.android.watch.budscontroller" to "耳机控制",
        "com.google.android.apps.wearable.assistant" to "Google 助理",
        "com.google.android.marvin.talkback" to "TalkBack",
        "com.android.settings" to "系统设置",
        "com.android.systemui" to "系统界面",
        "com.android.bluetooth" to "蓝牙",
        "com.android.shell" to "Shell",
        "com.android.vending" to "Google Play 商店",
        "com.google.android.gsf" to "Google 服务框架",
        "com.google.android.gms" to "Google Play 服务",
        "com.samsung.accessory" to "三星配件服务"
    )

    private val genericTails = setOf("app", "apps", "wear", "wearable", "watch", "main", "mobile", "android", "service", "services")

    fun resolve(packageName: String): String? = known[packageName]

    fun humanize(packageName: String): String {
        known[packageName]?.let { return it }
        val parts = packageName.split('.').filter { it.isNotBlank() }
        if (parts.isEmpty()) return packageName

        val tail = parts.last()
        val chosen = if (tail.lowercase() in genericTails && parts.size >= 2) {
            parts.dropLast(1).last()
        } else {
            tail
        }
        return chosen
            .replace('_', ' ')
            .replace('-', ' ')
            .split(' ')
            .filter { it.isNotBlank() }
            .joinToString(" ") { word ->
                if (word.length <= 3) word.uppercase()
                else word.replaceFirstChar { it.uppercaseChar() }
            }
            .ifBlank { packageName }
    }

    fun kindOf(packageName: String): AppKind = when {
        packageName.contains("watchface", true) || packageName.contains("watch.face", true) -> AppKind.WATCHFACE
        else -> AppKind.APP
    }
}
