package com.antforest.auto.schedule

import java.time.LocalDateTime
import java.time.LocalTime

/**
 * 定时任务时间计算与重试决策纯函数（无 Android 依赖，便于边界与跨天单元测试）。
 */
object ScheduleCalculator {

    private val MORNING_RETRY_CUTOFF: LocalTime = LocalTime.of(7, 55)
    const val MAX_MORNING_RETRIES = 3
    const val MORNING_RETRY_DELAY_MS = 120_000L

    /**
     * 每天 07:00、07:30 及 08:00 至 23:00 每小时执行一次收取（叠加 0~3 分钟随机抖动）。
     */
    fun nextHourlyStealTime(now: LocalDateTime, jitterSec: Long): LocalDateTime {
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

    /**
     * 下一次每日早间全量收割时间（叠加 0~4 分钟随机抖动防固定时间指纹）。
     */
    fun nextMorningTime(now: LocalDateTime, targetTime: LocalTime, jitterSec: Long): LocalDateTime {
        var next = LocalDateTime.of(now.toLocalDate(), targetTime).plusSeconds(jitterSec.coerceIn(0, 240))
        if (!next.isAfter(now.plusMinutes(1))) {
            next = next.plusDays(1)
        }
        return next
    }

    /**
     * 判断早间定时任务失败后是否应在 2 分钟后快速重试。
     */
    fun shouldRetryMorning(
        enteredForest: Boolean,
        source: String,
        inVerifyCooldown: Boolean,
        nowTime: LocalTime,
        currentRetryCount: Int
    ): Boolean {
        return !enteredForest &&
            source == "alarm" &&
            !inVerifyCooldown &&
            nowTime.isBefore(MORNING_RETRY_CUTOFF) &&
            currentRetryCount < MAX_MORNING_RETRIES
    }
}
