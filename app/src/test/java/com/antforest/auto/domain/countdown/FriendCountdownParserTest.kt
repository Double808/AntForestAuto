package com.antforest.auto.domain.countdown

import com.antforest.auto.vision.BoxBounds
import com.antforest.auto.vision.OcrTextBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class FriendCountdownParserTest {

    @Test
    fun parseCountdownMillisSupportsTreeAndLeaderboardFormats() {
        assertEquals((18 * 60 + 36) * 1000L, FriendCountdownParser.parseCountdownMillis("还剩 18:36"))
        assertEquals((3 * 60 + 45) * 1000L, FriendCountdownParser.parseCountdownMillis("03：45"))
        assertEquals((2 * 60 + 15) * 60_000L, FriendCountdownParser.parseCountdownMillis("2小时15分"))
        assertEquals(25 * 60_000L, FriendCountdownParser.parseCountdownMillis("25分钟后成熟"))
        assertEquals(45 * 1000L, FriendCountdownParser.parseCountdownMillis("45秒"))

        // 拒绝过期、跨天、3 段式 HH:MM:SS 长倒计时与 <5 秒噪声
        assertNull(FriendCountdownParser.parseCountdownMillis("3天后过期"))
        assertNull(FriendCountdownParser.parseCountdownMillis("还剩2天"))
        assertNull(FriendCountdownParser.parseCountdownMillis("17:35:54"))
        assertNull(FriendCountdownParser.parseCountdownMillis("00:02"))
        assertNull(FriendCountdownParser.parseCountdownMillis("128g"))
    }

    @Test
    fun extractTreeEarliestCountdownPicksSoonestBall() {
        val now = 50_000L
        val sky = listOf(
            OcrTextBox("68g", BoxBounds(300, 500, 360, 540)),
            OcrTextBox("还剩 22:10", BoxBounds(450, 520, 560, 555)),
            OcrTextBox("还剩 05:20", BoxBounds(650, 510, 760, 545))
        )
        val earliest = FriendCountdownParser.extractTreeEarliestCountdown("张小北", sky, now)
        assertNotNull(earliest)
        assertEquals("张小北", earliest!!.friendName)
        assertEquals(now + (5 * 60 + 20) * 1000L, earliest.matureAtMillis)
    }

    @Test
    fun extractLeaderboardPageCountdownsAssociatesRowFriendNames() {
        val now = 100_000L
        val items = listOf(
            // 第 1 行：序号 + 昵称 + 能量总克数 + 右侧倒计时角标
            OcrTextBox("1", BoxBounds(60, 500, 95, 540)),
            OcrTextBox("李壮壮", BoxBounds(240, 502, 380, 542)),
            OcrTextBox("142kg", BoxBounds(240, 548, 340, 578)),
            OcrTextBox("15分钟", BoxBounds(860, 505, 980, 540)),
            // 第 2 行：无匹配昵称时回退到位置标识
            OcrTextBox("890g", BoxBounds(260, 760, 340, 796)),
            OcrTextBox("08:30", BoxBounds(865, 760, 960, 796))
        )
        val result = FriendCountdownParser.extractLeaderboardPageCountdowns(
            items = items,
            screenWidth = 1080f,
            page = 2,
            now = now
        )
        assertEquals(2, result.size)
        assertEquals("李壮壮", result[0].friendName)
        assertEquals(now + 15 * 60_000L, result[0].matureAtMillis)
        assertEquals("好友@2_778", result[1].friendName)
        assertEquals(now + (8 * 60 + 30) * 1000L, result[1].matureAtMillis)
    }
}
