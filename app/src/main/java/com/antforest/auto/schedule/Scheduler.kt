package com.antforest.auto.schedule

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.antforest.auto.KeepAliveService
import com.antforest.auto.MainActivity
import com.antforest.auto.core.AppLog
import com.antforest.auto.data.Config
import com.antforest.auto.task.TaskType
import java.text.SimpleDateFormat
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import kotlin.random.Random

/** 精准定时：setAlarmClock（Doze 下也准点，且豁免后台启动前台服务限制）。 */
object Scheduler {

    fun scheduleOnce(ctx: Context, atMillis: Long, task: TaskType) =
        scheduleOnce(ctx, atMillis, task.id)

    fun scheduleOnce(ctx: Context, atMillis: Long, task: String) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val run = PendingIntent.getForegroundService(
            ctx,
            task.hashCode(),
            Intent(ctx, KeepAliveService::class.java)
                .setAction(KeepAliveService.ACTION_RUN)
                .putExtra("task", task)
                .putExtra("source", "alarm"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val show = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val canExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) am.canScheduleExactAlarms() else true
        am.setAlarmClock(AlarmManager.AlarmClockInfo(atMillis, show), run)
        AppLog.i(
            "已预约任务 [$task] @ ${SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA).format(Date(atMillis))} " +
                "(canExact=$canExact)"
        )
    }

    fun cancel(ctx: Context, task: TaskType) = cancel(ctx, task.id)

    fun cancel(ctx: Context, task: String) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val run = PendingIntent.getForegroundService(
            ctx,
            task.hashCode(),
            Intent(ctx, KeepAliveService::class.java)
                .setAction(KeepAliveService.ACTION_RUN)
                .putExtra("task", task)
                .putExtra("source", "alarm"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        am.cancel(run)
        AppLog.i("已取消定时任务 [$task]")
    }

    /** 每天 07:00、07:30 及 08:00 至 23:00 每小时执行一次收取（叠加 0~3 分钟随机抖动）。 */
    fun scheduleNextHourlySteal(ctx: Context) {
        if (!Config.hourlyEnabled(ctx)) {
            cancel(ctx, TaskType.HOURLY_STEAL)
            return
        }
        val next = ScheduleCalculator.nextHourlyStealTime(LocalDateTime.now(), Random.nextLong(0, 180))
        val atMillis = next.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        scheduleOnce(ctx, atMillis, TaskType.HOURLY_STEAL)
    }

    /** 预约下一次每日早间全量收割（叠加 0~4 分钟随机抖动防固定时间指纹）。 */
    fun scheduleNextMorning(ctx: Context) {
        if (!Config.morningEnabled(ctx)) {
            cancel(ctx, TaskType.MORNING_COLLECT)
            return
        }
        val targetTime = runCatching { LocalTime.parse(Config.morningTime(ctx)) }
            .getOrElse { LocalTime.of(7, 5) }
        val next = ScheduleCalculator.nextMorningTime(LocalDateTime.now(), targetTime, Random.nextLong(0, 240))
        val atMillis = next.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        scheduleOnce(ctx, atMillis, TaskType.MORNING_COLLECT)
    }
}
