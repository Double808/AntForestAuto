package com.antforest.auto

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import kotlin.random.Random

/** 精准定时：setAlarmClock（Doze 下也准点，且豁免后台启动前台服务限制）。 */
object Scheduler {
    fun scheduleOnce(ctx: Context, atMillis: Long, task: String) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val run = PendingIntent.getForegroundService(
            ctx, task.hashCode(),
            Intent(ctx, KeepAliveService::class.java)
                .setAction(KeepAliveService.ACTION_RUN)
                .putExtra("task", task)
                .putExtra("source", "alarm"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val show = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        am.setAlarmClock(AlarmManager.AlarmClockInfo(atMillis, show), run)
        AppLog.i("已预约任务 [$task] @ ${SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA).format(Date(atMillis))} (canExact=${am.canScheduleExactAlarms()})")
    }

    fun cancel(ctx: Context, task: String) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val run = PendingIntent.getForegroundService(
            ctx, task.hashCode(),
            Intent(ctx, KeepAliveService::class.java)
                .setAction(KeepAliveService.ACTION_RUN)
                .putExtra("task", task)
                .putExtra("source", "alarm"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        am.cancel(run)
        AppLog.i("已取消定时任务 [$task]")
    }

    internal fun nextHourlyStealTime(now: LocalDateTime, jitterSec: Long): LocalDateTime {
        val base = when {
            now.hour < 7 ->
                LocalDateTime.of(now.toLocalDate(), LocalTime.of(7, 0))
            now.toLocalTime().isBefore(LocalTime.of(7, 30)) ->
                LocalDateTime.of(now.toLocalDate(), LocalTime.of(7, 30))
            now.hour < 8 ->
                LocalDateTime.of(now.toLocalDate(), LocalTime.of(8, 0))
            now.hour < 23 ->
                now.withMinute(0).withSecond(0).withNano(0).plusHours(1)
            else ->
                LocalDateTime.of(now.toLocalDate().plusDays(1), LocalTime.of(7, 0))
        }
        return base.plusSeconds(jitterSec.coerceIn(0, 180))
    }

    internal fun nextMorningTime(now: LocalDateTime, targetTime: LocalTime, jitterSec: Long): LocalDateTime {
        var next = LocalDateTime.of(now.toLocalDate(), targetTime).plusSeconds(jitterSec.coerceIn(0, 240))
        if (!next.isAfter(now.plusMinutes(1))) {
            next = next.plusDays(1)
        }
        return next
    }

    /** 每天 07:00、07:30 及 08:00 至 23:00 每小时执行一次收取（叠加 0~3 分钟随机抖动）。 */
    fun scheduleNextHourlySteal(ctx: Context) {
        if (!Config.hourlyEnabled(ctx)) {
            cancel(ctx, "hourly_steal")
            return
        }
        val next = nextHourlyStealTime(LocalDateTime.now(), Random.nextLong(0, 180))
        scheduleOnce(ctx, next.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), "hourly_steal")
    }

    /** 预约下一次每日早间全量收割（叠加 0~4 分钟随机抖动防固定时间指纹）。 */
    fun scheduleNextMorning(ctx: Context) {
        if (!Config.morningEnabled(ctx)) {
            cancel(ctx, "morning_collect")
            return
        }
        val targetTime = runCatching { LocalTime.parse(Config.morningTime(ctx)) }
            .getOrElse { LocalTime.of(7, 5) }
        val next = nextMorningTime(LocalDateTime.now(), targetTime, Random.nextLong(0, 240))
        val atMillis = next.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        scheduleOnce(ctx, atMillis, "morning_collect")
    }
}

/** 前台常驻服务：保活 + 承载定时任务执行。 */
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
                PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            )
            .build()

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "后台常驻", NotificationManager.IMPORTANCE_LOW))
        startForeground(1, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        AppLog.i("前台保活服务已启动")
    }

    @Suppress("DEPRECATION")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_RUN -> {
                val task = intent.getStringExtra("task") ?: "m1_probe"
                TaskRunner.launch(this, task, intent.getStringExtra("source") ?: "service")
            }
            ACTION_MEDIA_PROJECTION -> {
                startForeground(
                    1, buildNotification(),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                )
                val rc = intent.getIntExtra("rc", 0)
                val data = intent.getParcelableExtra<Intent>("data")
                FastCapture.initInForegroundService(this, rc, data)
            }
        }
        return START_STICKY
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        AppLog.i("BootReceiver: ${intent.action}")
        KeepAliveService.start(ctx)
        Scheduler.scheduleNextMorning(ctx)
        Scheduler.scheduleNextHourlySteal(ctx)
        CountdownStore.scheduleNextSnipe(ctx)
    }
}
