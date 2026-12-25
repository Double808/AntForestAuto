package com.antforest.auto.domain.countdown

import com.antforest.auto.data.CountdownEntry
import com.antforest.auto.vision.BoxBounds
import com.antforest.auto.vision.OcrTextBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnCountdownTest {
    @Test
    fun fortyMinutesFromObservation() {
        val start = (7 * 60 + 5) * 60_000L
        for (label in listOf(
            "还剩 40：00",
            "可收取40:00",
            "可收取 40:00",
            "10g 可收取40:00",
            "可收40:00",
            "40分钟",
            "00:40:00",
            "40分0秒后可收取"
        )) {
            val dur = OwnCountdown.duration(label)
            assertEquals("label=$label", 40 * 60_000L, dur)
            val item = CountdownEntry("自己", start + dur!!, label, start, true)
            assertEquals((7 * 60 + 45) * 60_000L - OwnCountdown.OWN_LEAD_MS, OwnCountdown.wakeAt(item, start))
        }
        assertEquals(9 * 60_000L + 21_000L, OwnCountdown.duration("可收取09:21"))
        assertEquals(3_723_000L, OwnCountdown.duration("1小时2分3秒"))
        for (text in listOf("40g", "00:00", "10:62", "3天", "还剩8天", "7天长效双击卡将在3天后过期", "还剩", "排行榜")) {
            assertNull("should reject $text", OwnCountdown.duration(text))
        }
    }

    @Test
    fun fuzzyDurationAfterHintHandlesSplitLines() {
        assertTrue(OwnCountdown.isHintLabel("还剩"))
        assertTrue(OwnCountdown.isHintLabel("可收取"))
        assertFalse(OwnCountdown.isHintLabel("还剩25天"))
        assertEquals((6 * 60 + 2) * 1000L, OwnCountdown.durationAfterHint("O602"))
        assertEquals((6 * 60 + 2) * 1000L, OwnCountdown.durationAfterHint("06.02"))
        assertEquals((1 * 60 + 15) * 1000L, OwnCountdown.durationAfterHint("01:15"))
        assertEquals(7 * 1000L, OwnCountdown.durationAfterHint("00.07"))
        for (bad in listOf("90.07", "86次", "267g", "25天", "0000", "123")) {
            assertNull("should reject $bad", OwnCountdown.durationAfterHint(bad))
        }
    }

    @Test
    fun extractFromSkyOcrPairsTwoLineHintAndExcludesBadges() {
        val w = 1080
        val h = 2400
        val now = 10_000L
        val ocr = listOf(
            // 右上角 1t 徽章区域（rx=0.90, ry=0.22）应被排除
            OcrTextBox("还剩05:00", BoxBounds(950, 510, 1010, 545)),
            // 正常单行倒计时球（居中天空区）
            OcrTextBox("还剩 12:30", BoxBounds(450, 620, 550, 650)),
            // 双行拆分倒计时：上行「可收取」，紧邻下行「O602」
            OcrTextBox("可收取", BoxBounds(680, 600, 740, 625)),
            OcrTextBox("O602", BoxBounds(682, 628, 738, 652))
        )
        val extracted = OwnCountdown.extractFromSkyOcr(ocr, w, h, now)
        assertEquals(2, extracted.size)
        assertEquals(now + (12 * 60 + 30) * 1000L, extracted[0].matureAtMillis)
        assertEquals(now + (6 * 60 + 2) * 1000L, extracted[1].matureAtMillis)
        assertEquals("可收取O602", extracted[1].rawText)
        assertTrue(extracted.all { it.own })
    }

    @Test
    fun blockingOverlayDetection() {
        assertTrue(OwnCountdown.hasBlockingOverlay(listOf("蚂蚁森林", "我的活力值", "去兑换")))
        assertFalse(OwnCountdown.hasBlockingOverlay(listOf("还剩 08:15", "68g")))
    }

    @Test
    fun wakeAtLeadsOwnMaturityAndHandlesEdgeCases() {
        val now = 1_000_000L
        val farOwn = CountdownEntry("自己", now + 60_000L, "可收取01:00", now, true)
        assertEquals(now + 45_000L, OwnCountdown.wakeAt(farOwn, now))

        val imminentOwn = CountdownEntry("自己", now + 5_000L, "可收取00:05", now, true)
        assertEquals(now + 3_000L, OwnCountdown.wakeAt(imminentOwn, now))

        val overdueOwn = CountdownEntry("自己", now - 1_000L, "可收取00:01", now - 2_000L, true)
        assertEquals(now + 60_000L, OwnCountdown.wakeAt(overdueOwn, now))
    }

    @Test
    fun preserveOwnTimesAlongsideLegacyFriends() {
        val a = CountdownEntry("自己", 2_400_000, "40:00", 0, true)
        val b = a.copy(matureAtMillis = 3_000_000)
        val friend = CountdownEntry("自己", 2_500_000, "41:40", 0)
        val merged = OwnCountdown.merge(listOf(friend, a), listOf(a.copy(matureAtMillis = 2_402_000), b), 5_000)
        assertEquals(listOf(a, friend, b), merged)
        assertEquals(2_488_000L, OwnCountdown.wakeAt(friend, 5_000))
    }
}
