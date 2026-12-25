package com.antforest.auto.schedule

import com.antforest.auto.data.DailySummary
import com.antforest.auto.task.M3ActivitiesUseCase
import com.antforest.auto.task.TaskType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.LocalTime

class ScheduleCalculatorTest {
    @Test
    fun hourlyStealRespectsActiveWindowAndJitter() {
        val earlyMorning = LocalDateTime.of(2026, 12, 20, 6, 30)
        assertEquals(
            LocalDateTime.of(2026, 12, 20, 7, 1, 30),
            ScheduleCalculator.nextHourlyStealTime(earlyMorning, 90)
        )

        val afterSeven = LocalDateTime.of(2026, 12, 20, 7, 2)
        assertEquals(
            LocalDateTime.of(2026, 12, 20, 7, 30, 30),
            ScheduleCalculator.nextHourlyStealTime(afterSeven, 30)
        )

        val afterSevenThirty = LocalDateTime.of(2026, 12, 20, 7, 31)
        assertEquals(
            LocalDateTime.of(2026, 12, 20, 8, 0, 0),
            ScheduleCalculator.nextHourlyStealTime(afterSevenThirty, 0)
        )

        val beforeEight = LocalDateTime.of(2026, 12, 20, 7, 59)
        assertEquals(
            LocalDateTime.of(2026, 12, 20, 8, 0, 0),
            ScheduleCalculator.nextHourlyStealTime(beforeEight, 0)
        )

        val midDay = LocalDateTime.of(2026, 12, 20, 14, 25)
        assertEquals(
            LocalDateTime.of(2026, 12, 20, 15, 3, 0),
            ScheduleCalculator.nextHourlyStealTime(midDay, 999)
        )

        val lateNight = LocalDateTime.of(2026, 12, 20, 23, 10)
        assertEquals(
            LocalDateTime.of(2026, 12, 21, 7, 0, 45),
            ScheduleCalculator.nextHourlyStealTime(lateNight, 45)
        )
    }

    @Test
    fun morningTimeRollsToNextDayWhenTooCloseOrPassed() {
        val target = LocalTime.of(7, 5)
        val beforeTarget = LocalDateTime.of(2026, 12, 20, 6, 0)
        assertEquals(
            LocalDateTime.of(2026, 12, 20, 7, 7, 0),
            ScheduleCalculator.nextMorningTime(beforeTarget, target, 120)
        )

        val withinOneMinute = LocalDateTime.of(2026, 12, 20, 7, 4, 30)
        assertEquals(
            LocalDateTime.of(2026, 12, 21, 7, 5, 0),
            ScheduleCalculator.nextMorningTime(withinOneMinute, target, 0)
        )
    }

    @Test
    fun morningRetryPolicyEnforcesAlarmWindowCooldownAndMaxAttempts() {
        assertTrue(
            ScheduleCalculator.shouldRetryMorning(
                enteredForest = false,
                source = "alarm",
                inVerifyCooldown = false,
                nowTime = LocalTime.of(7, 12),
                currentRetryCount = 2
            )
        )
        // 已成功进入森林无需重试
        assertFalse(
            ScheduleCalculator.shouldRetryMorning(
                enteredForest = true,
                source = "alarm",
                inVerifyCooldown = false,
                nowTime = LocalTime.of(7, 12),
                currentRetryCount = 0
            )
        )
        // 手动 UI 触发不自动定时重试
        assertFalse(
            ScheduleCalculator.shouldRetryMorning(
                enteredForest = false,
                source = "ui",
                inVerifyCooldown = false,
                nowTime = LocalTime.of(7, 12),
                currentRetryCount = 0
            )
        )
        // 安全验证冷却期内禁止重试
        assertFalse(
            ScheduleCalculator.shouldRetryMorning(
                enteredForest = false,
                source = "alarm",
                inVerifyCooldown = true,
                nowTime = LocalTime.of(7, 12),
                currentRetryCount = 0
            )
        )
        // 超过 07:55 或满 3 次重试后不再重试
        assertFalse(
            ScheduleCalculator.shouldRetryMorning(
                enteredForest = false,
                source = "alarm",
                inVerifyCooldown = false,
                nowTime = LocalTime.of(7, 56),
                currentRetryCount = 0
            )
        )
        assertFalse(
            ScheduleCalculator.shouldRetryMorning(
                enteredForest = false,
                source = "alarm",
                inVerifyCooldown = false,
                nowTime = LocalTime.of(7, 20),
                currentRetryCount = 3
            )
        )
    }

    @Test
    fun dailyActivitiesOnlyTriggerAtOrAfterNoon() {
        // 07:00~08:00 及中午前只做偷取，不触发日常活动
        for (time in listOf(
            LocalTime.of(7, 0),
            LocalTime.of(7, 5),
            LocalTime.of(7, 30),
            LocalTime.of(8, 0),
            LocalTime.of(11, 59, 59)
        )) {
            assertFalse("morning at $time", ScheduleCalculator.shouldTriggerDailyActivities(TaskType.MORNING_COLLECT, time))
            assertFalse("hourly at $time", ScheduleCalculator.shouldTriggerDailyActivities(TaskType.HOURLY_STEAL, time))
        }

        // 12:00 及之后允许触发日常活动
        for (time in listOf(LocalTime.of(12, 0), LocalTime.of(12, 1, 30), LocalTime.of(18, 0))) {
            assertTrue("morning at $time", ScheduleCalculator.shouldTriggerDailyActivities(TaskType.MORNING_COLLECT, time))
            assertTrue("hourly at $time", ScheduleCalculator.shouldTriggerDailyActivities(TaskType.HOURLY_STEAL, time))
        }

        // 倒计时蹲点与仅收自己任务不夹带日常活动
        assertFalse(ScheduleCalculator.shouldTriggerDailyActivities(TaskType.COUNTDOWN_SNIPE, LocalTime.of(12, 30)))
        assertFalse(ScheduleCalculator.shouldTriggerDailyActivities(TaskType.COLLECT_OWN, LocalTime.of(12, 30)))
    }

    @Test
    fun pendingDailyActivitiesCheckSkipsOnceCompletedOrDisabled() {
        val doneAll = DailySummary("20261225", energyRainRounds = 2, whackMoleDone = true, patrolDone = true, rewardsDone = true)
        assertFalse(M3ActivitiesUseCase.hasPendingActivities(doneAll, true, true, true, true))

        val rainPending = doneAll.copy(energyRainRounds = 1)
        assertTrue(M3ActivitiesUseCase.hasPendingActivities(rainPending, true, true, true, true))
        assertFalse(M3ActivitiesUseCase.hasPendingActivities(rainPending, false, true, true, true))
    }
}
