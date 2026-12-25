package com.antforest.auto.core

import com.antforest.auto.data.CountdownEntry
import com.antforest.auto.data.CountdownQueuePolicy
import com.antforest.auto.data.DoubleClickMode
import com.antforest.auto.data.TimeWindow
import com.antforest.auto.task.DiagnosticDumper
import com.antforest.auto.task.TaskType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalTime

class CoreAndDataPoliciesTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun clampRectTapStaysInsideNormalAndDegenerateRectangles() {
        // 标准按钮：确保留出 >=2px 边缘安全距离
        val (x1, y1) = HumanMath.clampRectTap(100, 200, 300, 280, rawOffsetX = 999f, rawOffsetY = -999f)
        assertTrue(x1 in 102f..298f)
        assertTrue(y1 in 202f..278f)

        // 极窄或退化矩形（width <= 4）：绝不抛 IllegalArgumentException (min > max)
        val (x2, y2) = HumanMath.clampRectTap(50, 60, 52, 61, rawOffsetX = 20f, rawOffsetY = -20f)
        assertTrue(x2 in 50f..52f)
        assertTrue(y2 in 60f..61f)

        // 零宽退化矩形
        val (x3, y3) = HumanMath.clampRectTap(80, 90, 80, 90, rawOffsetX = 5f, rawOffsetY = 5f)
        assertEquals(80f, x3, 0.001f)
        assertEquals(90f, y3, 0.001f)
    }

    @Test
    fun timeWindowHandlesSameDayCrossMidnightAndInvalidInput() {
        assertTrue(TimeWindow.inWindow(LocalTime.of(7, 0), "06:45", "08:30"))
        assertFalse(TimeWindow.inWindow(LocalTime.of(8, 30), "06:45", "08:30"))

        // 跨零点窗口 23:00 ~ 07:00
        assertTrue(TimeWindow.inWindow(LocalTime.of(23, 30), "23:00", "07:00"))
        assertTrue(TimeWindow.inWindow(LocalTime.of(6, 59), "23:00", "07:00"))
        assertFalse(TimeWindow.inWindow(LocalTime.of(12, 0), "23:00", "07:00"))

        assertFalse(TimeWindow.inWindow(LocalTime.of(7, 0), "invalid", "08:00"))
    }

    @Test
    fun countdownQueuePolicyFiltersDueAndRespectsFriendHorizon() {
        val now = 1_000_000L
        val dueOwn = CountdownEntry("自己", now - 500, "00:05", now - 5_500, own = true)
        val dueFriend = CountdownEntry("好友A", now - 500, "00:05", now - 5_500, own = false)
        val futureFriend = CountdownEntry("好友B", now + 60_000, "01:00", now, own = false)

        // ownOnly=true 时只消费到期的自己能量，保留已到期但尚未去偷的好友记录
        val keptOwnOnly = CountdownQueuePolicy.filterAfterConsume(
            listOf(dueOwn, dueFriend, futureFriend),
            capturedAt = now,
            ownOnly = true
        )
        assertEquals(listOf(dueFriend, futureFriend), keptOwnOnly)

        val keptAll = CountdownQueuePolicy.filterAfterConsume(
            listOf(dueOwn, dueFriend, futureFriend),
            capturedAt = now,
            ownOnly = false
        )
        assertEquals(listOf(futureFriend), keptAll)

        // 好友超过 12 小时不设闹钟，自己能量超过 12 小时仍设闹钟（关闭静默窗校验以测试纯时间上限）
        val farFriend = CountdownEntry("远期好友", now + 13 * 3600_000L, "13小时", now, own = false)
        assertNull(CountdownQueuePolicy.computeNextSnipeWakeAt(listOf(farFriend), now, respectQuietHours = false))

        val farOwn = CountdownEntry("自己", now + 13 * 3600_000L, "13小时", now, own = true)
        assertEquals(
            farOwn.matureAtMillis - 15_000L,
            CountdownQueuePolicy.computeNextSnipeWakeAt(listOf(farFriend, farOwn), now, respectQuietHours = false)
        )

        // 夜间静默窗 23:30~06:50 不唤醒，跳过凌晨条目并命中白天条目
        val zone = java.time.ZoneId.of("Asia/Shanghai")
        val baseNow = java.time.ZonedDateTime.of(2026, 12, 25, 22, 0, 0, 0, zone).toInstant().toEpochMilli()
        val nightMature = java.time.ZonedDateTime.of(2026, 12, 26, 2, 15, 0, 0, zone).toInstant().toEpochMilli()
        val morningMature = java.time.ZonedDateTime.of(2026, 12, 26, 7, 20, 0, 0, zone).toInstant().toEpochMilli()
        val nightEntry = CountdownEntry("凌晨好友", nightMature, "4小时", baseNow, own = false)
        val dayEntry = CountdownEntry("早间好友", morningMature, "9小时", baseNow, own = false)
        assertNull(CountdownQueuePolicy.computeNextSnipeWakeAt(listOf(nightEntry), baseNow, respectQuietHours = true, zone = zone))
        assertEquals(
            com.antforest.auto.domain.countdown.OwnCountdown.wakeAt(dayEntry, baseNow),
            CountdownQueuePolicy.computeNextSnipeWakeAt(listOf(nightEntry, dayEntry), baseNow, respectQuietHours = true, zone = zone)
        )
    }

    @Test
    fun taskTypeAndDoubleClickModeRoundTripAllLegacyStrings() {
        for (t in TaskType.entries) {
            assertEquals(t, TaskType.fromId(t.id))
        }
        assertNull(TaskType.fromId("unknown_task"))
        assertEquals(DoubleClickMode.AUTO, DoubleClickMode.fromCode("UNKNOWN"))
        assertEquals(DoubleClickMode.ON, DoubleClickMode.fromCode("ON"))
    }

    @Test
    fun logAndDumpCleanupRotateOldestFiles() {
        val logDir = tempFolder.newFolder("logs")
        val now = 1_700_000_000_000L
        val oldLog = File(logDir, "20261201.log").apply {
            writeText("old")
            setLastModified(now - 9 * 24 * 3600_000L)
        }
        val freshLog = File(logDir, "20261225.log").apply {
            writeText("fresh")
            setLastModified(now - 1 * 24 * 3600_000L)
        }
        AppLog.cleanupOldLogs(logDir, now)
        assertFalse(oldLog.exists())
        assertTrue(freshLog.exists())

        val dumpDir = tempFolder.newFolder("dumps")
        repeat(25) { idx ->
            File(dumpDir, "dump_$idx.txt").apply {
                writeText("$idx")
                setLastModified(10_000L + idx * 1000L)
            }
        }
        DiagnosticDumper.cleanupDumps(dumpDir, maxFiles = 20)
        val remaining = dumpDir.listFiles()!!.map { it.name }.toSet()
        assertEquals(20, remaining.size)
        assertFalse("dump_0.txt" in remaining)
        assertTrue("dump_24.txt" in remaining)
    }
}
