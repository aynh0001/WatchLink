package com.wearlink.assistant

import android.app.Application
import com.wearlink.assistant.core.AdbRepository
import com.wearlink.assistant.core.MdnsDiscovery
import com.wearlink.assistant.data.Prefs

class WatchApp : Application() {

    lateinit var repo: AdbRepository
        private set

    lateinit var prefs: Prefs
        private set

    lateinit var discovery: MdnsDiscovery
        private set

    /**
     * 由 MainActivity 注册：申请「本地网络」权限并挂起等待用户选择结果。
     *
     * 不在启动时就申请——Android 16 / ColorOS 把本地网络做成了访问题权限，
     * 进程一起来就发组播会让系统每次都弹「腕联想要连接到本地网络中的设备」。
     * 现在只在用户点「连接 / 扫描 / 配对」时才申请，弹窗时机才符合预期。
     */
    var requestLocalNetwork: (suspend () -> Boolean)? = null

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        repo = AdbRepository(this)
        discovery = MdnsDiscovery(this)
    }
}
