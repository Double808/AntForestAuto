package com.antforest.auto

import org.junit.Assert.*
import org.junit.Test

class OwnCountdownTest {
    @Test fun fortyMinutesFromObservation() {
        val start = (7 * 60 + 5) * 60_000L
        for (label in listOf("还剩 40：00", "40分钟", "00:40:00", "40分0秒后可收取")) {
            val item = CountdownEntry("自己", start + OwnCountdown.duration(label)!!, label, start, true)
            assertEquals((7 * 60 + 45) * 60_000L + 1000, OwnCountdown.wakeAt(item, start))
        }
        assertEquals(3_723_000L, OwnCountdown.duration("1小时2分3秒"))
        for (text in listOf("40g", "00:00", "10:62", "3天", "还剩", "排行榜")) {
            assertNull(OwnCountdown.duration(text))
        }
    }

    @Test fun preserveOwnTimesAlongsideLegacyFriends() {
        val a = CountdownEntry("自己", 2400000, "40:00", 0, true)
        val b = a.copy(matureAtMillis = 3000000)
        val friend = CountdownEntry("自己", 2500000, "41:40", 0)
        val merged = OwnCountdown.merge(listOf(friend, a), listOf(a.copy(matureAtMillis = 2400500), b), 5000)
        assertEquals(listOf(a, friend, b), merged)
        assertEquals(2488000L, OwnCountdown.wakeAt(friend, 5000))
    }
}
