package com.wearlink.assistant.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.wearlink.assistant.MainActivity
import com.wearlink.assistant.R
import com.wearlink.assistant.WatchApp
import com.wearlink.assistant.data.WatchDevice

/**
 * 连接保活前台服务。
 *
 * ColorOS 对后台应用管控较严，ADB 会话必须挂在前台服务上，否则锁屏几分钟后
 * Socket 会被回收。通知常驻同时给用户一个「连接仍在」的明确信号。
 */
class AdbSessionService : Service() {

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_DISCONNECT) {
            runCatching { (application as WatchApp).repo.disconnect() }
            stopSelf()
            return START_NOT_STICKY
        }

        val label = intent?.getStringExtra(EXTRA_DEVICE) ?: "手表"
        val notification = buildNotification(label)
        runCatching {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                } else {
                    0
                }
            )
        }
        // 不要用 START_STICKY：服务被系统杀掉后会在后台被重建，
        // 此时 Android 12+ 禁止后台启动前台服务，会触发 "did not then call startForeground" 崩溃。
        return START_NOT_STICKY
    }

    /**
     * Android 15+ 对 dataSync 前台服务有累计时长上限，超时后系统会回调这里。
     * 不处理会被判定为 ANR，因此主动断开并结束服务。
     */
    override fun onTimeout(startId: Int) {
        runCatching { (application as WatchApp).repo.disconnect() }
        stopSelf()
    }

    private fun buildNotification(label: String): Notification {
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val disconnectIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, AdbSessionService::class.java).setAction(ACTION_DISCONNECT),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.notif_session_title))
            .setContentText("$label · 无线调试通道保持中")
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(0, getString(R.string.notif_action_disconnect), disconnectIntent)
            .build()
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_session),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "保持与手表的无线调试连接"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        private const val CHANNEL_ID = "watchlink_session"
        private const val NOTIFICATION_ID = 1001
        private const val ACTION_DISCONNECT = "com.wearlink.assistant.DISCONNECT"
        private const val EXTRA_DEVICE = "device_label"

        fun start(context: Context, device: WatchDevice) {
            val intent = Intent(context, AdbSessionService::class.java)
                .putExtra(EXTRA_DEVICE, device.displayName)
            runCatching { ContextCompat.startForegroundService(context, intent) }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, AdbSessionService::class.java)) }
        }
    }
}
