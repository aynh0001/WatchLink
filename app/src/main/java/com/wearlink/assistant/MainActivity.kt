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
import com.wearlink.assistant.ui.WatchLinkApp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class MainActivity : ComponentActivity() {

    private val vm: WatchViewModel by viewModels()
    private val pendingApk = MutableStateFlow<Uri?>(null)

    /** 正在等用户点「允许 / 不连接」的那次请求，用于把结果回传给 ViewModel。 */
    private var localNetResult: CompletableDeferred<Boolean>? = null

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val localNetworkPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            localNetResult?.complete(granted)
            localNetResult = null
            vm.refreshLocalNetPermission()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // 把「申请本地网络权限」的入口交给 ViewModel。
        // 关键：这里不主动调用，等用户真的点了「连接 / 扫描 / 配对」才弹窗。
        // 之前一启动就申请 + 后台扫描，导致每次打开应用都被系统拦一次。
        (application as WatchApp).requestLocalNetwork = ::ensureLocalNetwork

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

    override fun onResume() {
        super.onResume()
        // 用户可能刚从系统设置里改完权限回来，刷新一次状态
        vm.refreshLocalNetPermission()
    }

    override fun onDestroy() {
        // 只在真正退出时解绑。配置变更（旋转、深色模式切换）会重建 Activity，
        // 这时若把回调置空，存活下来的 ViewModel 正好调一次就会拿到 null，
        // 用户会看到莫名其妙的「没有权限」。
        if (isFinishing) {
            // 用 complete(false) 而不是 cancel：cancel 会让等待方抛 CancellationException，
            // 虽然不会崩，但会在日志里留下一条无意义的协程取消堆栈。
            (application as WatchApp).requestLocalNetwork = null
            localNetResult?.complete(false)
            localNetResult = null
        }
        super.onDestroy()
    }

    /**
     * 申请「本地网络」权限并等待用户选择。
     *
     * 已授权直接返回 true；系统低于 Android 16 也直接 true。
     * 用户点「不连接」或 30 秒无响应都返回 false，由调用方给出可读提示，
     * 不会让界面一直转圈。
     */
    private suspend fun ensureLocalNetwork(): Boolean {
        if (Build.VERSION.SDK_INT < 36) return true
        if (checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) ==
            PackageManager.PERMISSION_GRANTED
        ) return true

        // 已经有一个对话框在等用户操作，直接等它的结果，别叠第二个
        localNetResult?.let { pending ->
            return withTimeoutOrNull(LOCAL_NET_TIMEOUT_MS) { pending.await() } == true
        }

        val deferred = CompletableDeferred<Boolean>()
        localNetResult = deferred
        withContext(Dispatchers.Main) {
            runCatching {
                localNetworkPermission.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
            }.onFailure {
                // 没有可用的 Activity（例如应用在后台）。必须把占位清掉，
                // 否则后续调用会一直等这个已失败的结果，再也弹不出授权框
                if (localNetResult === deferred) localNetResult = null
                deferred.complete(false)
            }
        }

        val granted = withTimeoutOrNull(LOCAL_NET_TIMEOUT_MS) { deferred.await() }
        if (granted == null && localNetResult === deferred) localNetResult = null
        return granted == true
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

    private companion object {
        const val LOCAL_NET_TIMEOUT_MS = 30_000L
    }
}
