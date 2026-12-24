package com.antforest.auto

import org.junit.Assert.*
import org.junit.Test

class OwnCountdownTest {
    @Test fun fortyMinutesFromObservation() {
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

    @Test fun fuzzyDurationAfterHintHandlesSplitLines() {
        assertTrue(OwnCountdown.isHintLabel("还剩"))
        assertTrue(OwnCountdown.isHintLabel("可收取"))
        assertFalse(OwnCountdown.isHintLabel("还剩25天"))
        assertEquals((6 * 60 + 2) * 1000L, OwnCountdown.durationAfterHint("O602"))
        assertEquals((6 * 60 + 2) * 1000L, OwnCountdown.durationAfterHint("06.02"))
        assertEquals((1 * 60 + 15) * 1000L, OwnCountdown.durationAfterHint("I1:15".replace("I1", "01")))
        assertEquals(7 * 1000L, OwnCountdown.durationAfterHint("00.07"))
        for (bad in listOf("90.07", "86次", "267g", "25天", "0000", "123")) {
            assertNull("should reject $bad", OwnCountdown.durationAfterHint(bad))
        }
    }

    @Test fun wakeAtLeadsOwnMaturityAndHandlesEdgeCases() {
        val now = 1_000_000L
        val farOwn = CountdownEntry("自己", now + 60_000L, "可收取01:00", now, true)
        assertEquals(now + 45_000L, OwnCountdown.wakeAt(farOwn, now))

        val imminentOwn = CountdownEntry("自己", now + 5_000L, "可收取00:05", now, true)
        assertEquals(now + 3_000L, OwnCountdown.wakeAt(imminentOwn, now))

        val overdueOwn = CountdownEntry("自己", now - 1_000L, "可收取00:01", now - 2_000L, true)
        assertEquals(now + 60_000L, OwnCountdown.wakeAt(overdueOwn, now))
    }

    @Test fun preserveOwnTimesAlongsideLegacyFriends() {
        val a = CountdownEntry("自己", 2400000, "40:00", 0, true)
        val b = a.copy(matureAtMillis = 3000000)
        val friend = CountdownEntry("自己", 2500000, "41:40", 0)
        val merged = OwnCountdown.merge(listOf(friend, a), listOf(a.copy(matureAtMillis = 2402000), b), 5000)
        assertEquals(listOf(a, friend, b), merged)
        assertEquals(2488000L, OwnCountdown.wakeAt(friend, 5000))
    }
}
