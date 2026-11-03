package com.wearlink.assistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.viewmodel.compose.viewModel
import com.wearlink.assistant.ui.WatchLinkApp
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {

    private val vm: WatchViewModel by viewModels()
    private val pendingApk = MutableStateFlow<Uri?>(null)

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val localNetworkPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) vm.log("未授予本地网络权限，可能搜不到手表或连不上")
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val prefs = (application as WatchApp).prefs
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            !prefs.notifAsked
        ) {
            // 只问一次：反复弹窗会被用户当成骚扰，后续可在「应用信息 / 权限」里手动开启
            prefs.notifAsked = true
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        // Android 16 起访问局域网需要单独授权（本地网络保护）。没有它，连 Wi-Fi 与热点场景
        // 的 mDNS 组播和 ADB 连接都可能被系统静默拦截，表现就是「扫不到手表」。
        if (Build.VERSION.SDK_INT >= 36 &&
            checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED &&
            !prefs.localNetAsked
        ) {
            prefs.localNetAsked = true
            localNetworkPermission.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
        }

        captureIntent(intent)

        setContent {
            val uri by pendingApk.collectAsState()
            LaunchedEffect(uri) {
                uri?.let {
                    vm.pickApk(it)
                    pendingApk.value = null
                }
            }
            WatchLinkApp(vm)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        captureIntent(intent)
    }

    private fun captureIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_VIEW) {
            intent.data?.let { pendingApk.value = it }
        }
    }
}
