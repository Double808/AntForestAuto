package com.antforest.auto.game

import com.antforest.auto.game.ChancePolicy.Box
import org.junit.Assert.*
import org.junit.Test

class ChancePolicyTest {
    private val header = listOf(Box("明细", 930, 582, 99, 41), Box("一键连抽10次", 559, 353, 206, 46),
        Box("每日24点更新任务", 540, 2195, 590, 53))

    private fun row(button: String, title: String, detail: String, y: Int = 899) = listOf(
        Box(title, 420, y - 28, 360, 66), Box(detail, 450, y + 35, 400, 47),
        Box(button, 914, y, 174, 72)
    )

    private fun candidates(rows: List<Box>) = ChancePolicy.actions(header + rows, 1080, 2400)

    @Test fun independentThemesAndRepeatedMarketRows() {
        val snow = Box("故宫文化公益林", 372, 458, 283, 57)
        val lantern = Box("寻宝公益林", 332, 653, 203, 58)
        assertEquals(ChancePolicy.Theme.SNOW, ChancePolicy.theme(header + snow))
        assertEquals(ChancePolicy.Theme.LANTERN, ChancePolicy.theme(header + lantern))
        assertNull(ChancePolicy.theme(header + lantern + snow))
        val market = row("去逛逛", "去森林市集逛一逛", "浏览市集15s，可得1次机会")
        fun attempt(i: Int) = candidates(market + Box("($i/2)", 658, 871, 96, 66))
        assertNotEquals(attempt(0).single().key, attempt(1).single().key)
        assertTrue(attempt(2).isEmpty())
    }

    @Test fun taskAndClaimAreMatchedToTheirOwnRows() {
        val rows = row("去逛逛", "去森林市集逛一逛(0/2)", "浏览市集15s，可得1次机会") +
            row("领取", "支持故宫日历·种树礼盒", "完成可得1次抽奖次数", 1094) +
            row("去逛逛", "去蚂蚁庄园做公益", "完成可得1次机会", 1287) +
            row("马上玩", "玩一玩奇幻果园", "浏览30s，可得1次机会", 1482) +
            row("马上玩", "【限时】玩游戏得2次机会", "通过1关得2次机会", 1677)
        assertEquals(listOf(0, 19, 18, 40), candidates(rows).map { it.seconds })
        assertTrue(ChancePolicy.actions(rows, 1080, 2400).isEmpty())
    }

    @Test fun neverSpendOrDraw() {
        for (button in listOf("立即抽奖", "去抽奖", "抽一抽", "再抽一次", "去兑换", "签到", "一键连抽10次", "去领取")) {
            assertTrue(candidates(row(button, "任务", "完成可得1次机会")).isEmpty())
            assertFalse(DailyRewardsPolicy.isLotteryEntryLabel(button) && button != "去抽奖")
        }
        assertTrue(candidates(row("领取", "消耗活力值得机会", "消耗20活力值，兑1次抽奖机会")).isEmpty())
        assertTrue(candidates(row("马上玩", "游戏", "浏览15s，可得1次机会")).isEmpty())
        assertTrue(candidates(row("去看看", "已满(2/2)", "完成可得1次机会")).isEmpty())
        assertTrue(candidates(row("去看看", "访问", "完成可得1次机会", 2356)).isEmpty())
        assertTrue(candidates(row("去看看", "访问", "完成可得1次机会", 1094)).isNotEmpty())
    }
}
