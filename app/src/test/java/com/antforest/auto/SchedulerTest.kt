package com.antforest.auto

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.LocalTime

class SchedulerTest {
    @Test
    fun hourlyStealRespectsActiveWindowAndJitter() {
        val earlyMorning = LocalDateTime.of(2026, 12, 20, 6, 30)
        assertEquals(
            LocalDateTime.of(2026, 12, 20, 7, 1, 30),
            Scheduler.nextHourlyStealTime(earlyMorning, 90)
        )

        val afterSeven = LocalDateTime.of(2026, 12, 20, 7, 2)
        assertEquals(
            LocalDateTime.of(2026, 12, 20, 7, 30, 30),
            Scheduler.nextHourlyStealTime(afterSeven, 30)
        )

        val afterSevenThirty = LocalDateTime.of(2026, 12, 20, 7, 31)
        assertEquals(
            LocalDateTime.of(2026, 12, 20, 8, 0, 0),
            Scheduler.nextHourlyStealTime(afterSevenThirty, 0)
        )

        val beforeEight = LocalDateTime.of(2026, 12, 20, 7, 59)
        assertEquals(
            LocalDateTime.of(2026, 12, 20, 8, 0, 0),
            Scheduler.nextHourlyStealTime(beforeEight, 0)
        )

        val midDay = LocalDateTime.of(2026, 12, 20, 14, 25)
        assertEquals(
            LocalDateTime.of(2026, 12, 20, 15, 3, 0),
            Scheduler.nextHourlyStealTime(midDay, 999)
        )

        val lateNight = LocalDateTime.of(2026, 12, 20, 23, 10)
        assertEquals(
            LocalDateTime.of(2026, 12, 21, 7, 0, 45),
            Scheduler.nextHourlyStealTime(lateNight, 45)
        )
    }

    @Test
    fun morningTimeRollsToNextDayWhenTooCloseOrPassed() {
        val target = LocalTime.of(7, 5)
        val beforeTarget = LocalDateTime.of(2026, 12, 20, 6, 0)
        assertEquals(
            LocalDateTime.of(2026, 12, 20, 7, 7, 0),
            Scheduler.nextMorningTime(beforeTarget, target, 120)
        )

        val withinOneMinute = LocalDateTime.of(2026, 12, 20, 7, 4, 30)
        assertEquals(
            LocalDateTime.of(2026, 12, 21, 7, 5, 0),
            Scheduler.nextMorningTime(withinOneMinute, target, 0)
        )
    }
}
