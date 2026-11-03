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

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        repo = AdbRepository(this)
        discovery = MdnsDiscovery(this)
    }
}
