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
