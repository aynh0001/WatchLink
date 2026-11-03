package com.wearlink.assistant.data

import android.content.Context
import com.wearlink.assistant.ui.theme.ThemeMode
import org.json.JSONArray
import org.json.JSONObject

class Prefs(context: Context) {

    private val sp = context.getSharedPreferences("watchlink_prefs", Context.MODE_PRIVATE)

    var device: WatchDevice?
        get() = sp.getString(KEY_DEVICE, null)?.let { raw ->
            runCatching {
                val json = JSONObject(raw)
                WatchDevice(
                    model = json.optString("model"),
                    ip = json.optString("ip"),
                    connectPort = json.optInt("port"),
                    lastConnectedAt = json.optLong("ts")
                )
            }.getOrNull()
        }
        set(value) {
            sp.edit().apply {
                if (value == null) remove(KEY_DEVICE) else putString(
                    KEY_DEVICE,
                    JSONObject()
                        .put("model", value.model)
                        .put("ip", value.ip)
                        .put("port", value.connectPort)
                        .put("ts", value.lastConnectedAt)
                        .toString()
                )
            }.apply()
        }

    var history: List<InstallRecord>
        get() {
            val raw = sp.getString(KEY_HISTORY, null) ?: return emptyList()
            return runCatching {
                val array = JSONArray(raw)
                (0 until array.length()).mapNotNull { index ->
                    val json = array.optJSONObject(index) ?: return@mapNotNull null
                    InstallRecord(
                        packageName = json.optString("pkg"),
                        label = json.optString("label"),
                        timestamp = json.optLong("ts"),
                        success = json.optBoolean("ok", true),
                        version = json.optString("ver")
                    )
                }
            }.getOrDefault(emptyList())
        }
        set(value) {
            val array = JSONArray()
            value.take(30).forEach { record ->
                array.put(
                    JSONObject()
                        .put("pkg", record.packageName)
                        .put("label", record.label)
                        .put("ts", record.timestamp)
                        .put("ok", record.success)
                        .put("ver", record.version)
                )
            }
            sp.edit().putString(KEY_HISTORY, array.toString()).apply()
        }

    fun addHistory(record: InstallRecord) {
        history = (listOf(record) + history.filterNot { it.packageName == record.packageName }).take(30)
    }

    var themeMode: ThemeMode
        get() = runCatching { ThemeMode.valueOf(sp.getString(KEY_THEME, ThemeMode.DARK.name) ?: "DARK") }
            .getOrDefault(ThemeMode.DARK)
        set(value) = sp.edit().putString(KEY_THEME, value.name).apply()

    var autoConnect: Boolean
        get() = sp.getBoolean(KEY_AUTO_CONNECT, true)
        set(value) = sp.edit().putBoolean(KEY_AUTO_CONNECT, value).apply()

    var lastIp: String
        get() = sp.getString(KEY_LAST_IP, "") ?: ""
        set(value) = sp.edit().putString(KEY_LAST_IP, value).apply()

    var lastPairPort: String
        get() = sp.getString(KEY_LAST_PAIR_PORT, "") ?: ""
        set(value) = sp.edit().putString(KEY_LAST_PAIR_PORT, value).apply()

    var lastCode: String
        get() = sp.getString(KEY_LAST_CODE, "") ?: ""
        set(value) = sp.edit().putString(KEY_LAST_CODE, value).apply()

    var lastConnectPort: String
        get() = sp.getString(KEY_LAST_CONNECT_PORT, "") ?: ""
        set(value) = sp.edit().putString(KEY_LAST_CONNECT_PORT, value).apply()

    var notifAsked: Boolean
        get() = sp.getBoolean(KEY_NOTIF_ASKED, false)
        set(value) = sp.edit().putBoolean(KEY_NOTIF_ASKED, value).apply()

    /** Android 16+ 的「本地网络」授权只申请一次，用户拒绝后不再反复弹。 */
    var localNetAsked: Boolean
        get() = sp.getBoolean(KEY_LOCAL_NET_ASKED, false)
        set(value) = sp.edit().putBoolean(KEY_LOCAL_NET_ASKED, value).apply()

    /** 终端里执行过的命令，最新的一条在最前面。命令都是单行，直接用换行分隔即可。 */
    var terminalHistory: List<String>
        get() = sp.getString(KEY_TERM_HISTORY, "")
            ?.lineSequence()
            ?.filter { it.isNotBlank() }
            ?.toList()
            ?: emptyList()
        set(value) = sp.edit()
            .putString(KEY_TERM_HISTORY, value.filter { it.isNotBlank() }.take(30).joinToString("\n"))
            .apply()

    var guideDismissed: Boolean
        get() = sp.getBoolean(KEY_GUIDE_DISMISSED, false)
        set(value) = sp.edit().putBoolean(KEY_GUIDE_DISMISSED, value).apply()

    private companion object {
        const val KEY_DEVICE = "device"
        const val KEY_HISTORY = "history"
        const val KEY_THEME = "theme"
        const val KEY_AUTO_CONNECT = "auto_connect"
        const val KEY_LAST_IP = "last_ip"
        const val KEY_LAST_PAIR_PORT = "last_pair_port"
        const val KEY_LAST_CODE = "last_code"
        const val KEY_LAST_CONNECT_PORT = "last_connect_port"
        const val KEY_GUIDE_DISMISSED = "guide_dismissed"
        const val KEY_NOTIF_ASKED = "notif_asked"
        const val KEY_LOCAL_NET_ASKED = "local_net_asked"
        const val KEY_TERM_HISTORY = "terminal_history"
    }
}
