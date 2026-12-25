package com.antforest.auto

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
import com.antforest.auto.core.AppLog
import com.antforest.auto.task.TaskRunner
import com.antforest.auto.task.TaskType
import com.antforest.auto.vision.FastCapture

/** 前台常驻服务：保活 + 承载定时任务执行 + Android 14/15 MediaProjection 前台类型升级。 */
class KeepAliveService : Service() {
    companion object {
        const val ACTION_RUN = "com.antforest.auto.RUN"
        const val ACTION_MEDIA_PROJECTION = "com.antforest.auto.MEDIA_PROJECTION"
        private const val CH = "keepalive"

        fun start(ctx: Context) = runCatching {
            ctx.startForegroundService(Intent(ctx, KeepAliveService::class.java))
        }.onFailure { AppLog.w("启动前台服务失败: ${it.message}") }

        fun upgradeForMediaProjection(ctx: Context, resultCode: Int, data: Intent) = runCatching {
            ctx.startForegroundService(
                Intent(ctx, KeepAliveService::class.java)
                    .setAction(ACTION_MEDIA_PROJECTION)
                    .putExtra("rc", resultCode)
                    .putExtra("data", data)
            )
        }.onFailure { AppLog.e("升级 MediaProjection 前台服务失败", it) }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildNotification(): Notification =
        Notification.Builder(this, CH)
            .setContentTitle("森林助手运行中")
            .setContentText("等待下一次定时任务")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setOngoing(true)
            .setContentIntent(
                PendingIntent.getActivity(
                    this,
                    0,
                    Intent(this, MainActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE
                )
            )
            .build()

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "后台常驻", NotificationManager.IMPORTANCE_LOW))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(1, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, buildNotification())
        }
        AppLog.i("前台保活服务已启动")
    }

    @Suppress("DEPRECATION")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_RUN -> {
                val task = intent.getStringExtra("task") ?: TaskType.M1_PROBE.id
                TaskRunner.launch(this, task, intent.getStringExtra("source") ?: "service")
            }
            ACTION_MEDIA_PROJECTION -> {
                val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                } else {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                }
                startForeground(1, buildNotification(), fgsType)
                val rc = intent.getIntExtra("rc", 0)
                val data = intent.getParcelableExtra<Intent>("data")
                FastCapture.initInForegroundService(this, rc, data)
            }
        }
        return START_STICKY
    }
}
