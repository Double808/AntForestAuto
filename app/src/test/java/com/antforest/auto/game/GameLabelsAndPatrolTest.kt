package com.antforest.auto.game

import com.antforest.auto.game.PatrolDecisionEngine.PatrolButton
import com.antforest.auto.game.PatrolDecisionEngine.PatrolDialogDecision
import com.antforest.auto.game.plugins.DailyRewardsPlugin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GameLabelsAndPatrolTest {
    @Test
    fun invitationIsNotAStartButton() {
        val invite = "送好友机会，再来一场能量雨"
        assertTrue(GameLabels.rainInvite(invite))
        assertFalse(GameLabels.rainStart(invite))
        assertFalse(GameLabels.rainInvite("能量雨赠送好友呢称(留空送首"))
        assertTrue(GameLabels.rainStart("再来一场！"))
        assertTrue(GameLabels.rainStart("去开启"))
    }

    @Test
    fun sendActionIsNotAnInvitationEntry() {
        assertTrue(GameLabels.sendButton("送TA机会"))
        assertFalse(GameLabels.rainInvite("送TA机会"))
        assertFalse(GameLabels.sendButton("已赠送"))
    }

    @Test
    fun autoStartNeedsLiveTimer() {
        assertTrue(GameLabels.moleRunning(listOf("剩余时间", "00：13")))
        assertFalse(GameLabels.moleRunning(listOf("返回蚂蚁森林")))
        assertFalse(GameLabels.moleRunning(listOf("剩余时间 00:00")))
        assertTrue(GameLabels.moleStart("开始打地鼠"))
        assertFalse(GameLabels.moleStart("明日再来"))
    }

    @Test
    fun readCounter() {
        assertEquals(0, GameLabels.steps(listOf("×0")))
        assertEquals(0, GameLabels.steps(listOf("×O")))
        assertEquals(12, GameLabels.steps(listOf("Go!", "x 12")))
        assertNull(GameLabels.steps(listOf("×0", "×1")))
    }

    @Test
    fun patrolDialogDecisions() {
        val cont = PatrolDecisionEngine.decideDialog(
            listOf("你发现了", "冬日偶遇"),
            listOf(PatrolButton("继续巡护 ×2", 0), PatrolButton("关闭", 1))
        )
        assertEquals(PatrolDialogDecision.ContinuePatrol(0, 2), cont)

        val exhausted = PatrolDecisionEngine.decideDialog(
            listOf("恭喜获得事件奖励", "15g"),
            listOf(PatrolButton("继续巡护 ×0", 0), PatrolButton("关闭", 1))
        )
        assertEquals(PatrolDialogDecision.Exhausted(1), exhausted)

        val trace = PatrolDecisionEngine.decideDialog(
            listOf("你发现了", "好奇的水鹿"),
            listOf(PatrolButton("播放视频", 0), PatrolButton("追寻踪迹", 1))
        )
        assertEquals(PatrolDialogDecision.ClickAction(1, "追寻踪迹"), trace)

        val partner = PatrolDecisionEngine.decideDialog(
            listOf("恭喜获得巡护伙伴", "高原鼠兔"),
            listOf(PatrolButton("暂不设置", 0), PatrolButton("设为巡护伙伴", 1))
        )
        assertEquals(PatrolDialogDecision.ClickAction(0, "暂不设置"), partner)

        val skip = PatrolDecisionEngine.decideDialog(
            listOf("发现新事件", "发源于心的保护"),
            listOf(PatrolButton("跳过", 0))
        )
        assertEquals(PatrolDialogDecision.ClickAction(0, "跳过"), skip)

        val moreNoClaim = PatrolDecisionEngine.decideDialog(
            listOf("去看科普视频", "可得1次巡护机会", "走2000步，兑巡护机会"),
            listOf(PatrolButton("关闭", 0), PatrolButton("继续看", 1))
        )
        assertEquals(PatrolDialogDecision.Exhausted(0), moreNoClaim)

        val moreClaim = PatrolDecisionEngine.decideDialog(
            listOf("走2000步，兑巡护机会", "可得1次巡护机会"),
            listOf(PatrolButton("关闭", 0), PatrolButton("继续看", 1), PatrolButton("领取", 2))
        )
        assertEquals(PatrolDialogDecision.ClickAction(2, "领取步数:领取"), moreClaim)

        val fallback = PatrolDecisionEngine.decideDialog(
            listOf("未知活动弹窗"),
            listOf(PatrolButton("去看看", 0), PatrolButton("关闭", 1))
        )
        assertEquals(PatrolDialogDecision.ClickAction(1, "关闭"), fallback)

        val stashProp = PatrolDecisionEngine.decideDialog(
            listOf("获得一个新道具", "遥控步数"),
            listOf(PatrolButton("暂存道具", 0), PatrolButton("立即使用", 1), PatrolButton("关闭", 2))
        )
        assertEquals(PatrolDialogDecision.ClickAction(0, "暂存道具"), stashProp)

        val dropProp = PatrolDecisionEngine.decideDialog(
            listOf("获得一个新道具", "通知巡护伙伴"),
            listOf(PatrolButton("通知巡护伙伴", 0), PatrolButton("放弃道具", 1), PatrolButton("立即使用", 2))
        )
        assertEquals(PatrolDialogDecision.ClickAction(1, "放弃道具"), dropProp)

        val confirmDrop = PatrolDecisionEngine.decideDialog(
            listOf("确定放弃使用该道具吗？", "放弃后该道具将失效不可再用"),
            listOf(PatrolButton("放弃道具", 0), PatrolButton("我再想想", 1), PatrolButton("关闭", 2))
        )
        assertEquals(PatrolDialogDecision.ClickAction(0, "放弃道具"), confirmDrop)

        val trapSkip = PatrolDecisionEngine.decideDialog(
            listOf("匹配到巡护伙伴", "巡护陷阱已生效，正在收取TA的能量"),
            listOf(PatrolButton("跳过", 0))
        )
        assertEquals(PatrolDialogDecision.ClickAction(0, "跳过"), trapSkip)
    }

    @Test
    fun stalledPatrolStopsEvenWithMissingFrames() {
        val p = PatrolProgress()
        repeat(3) { assertTrue(p.canRoll(2)) }
        assertTrue(p.canRoll(1))
        assertTrue(p.canRoll(null))
        assertTrue(p.canRoll(1))
        assertFalse(p.canRoll(1))
        assertFalse(PatrolProgress().canRoll(0))
    }

    @Test
    fun dailyRewardsClaimButtonFiltering() {
        assertTrue(DailyRewardsPlugin.isClaimableButtonLabel("立即领取"))
        assertTrue(DailyRewardsPlugin.isClaimableButtonLabel("签到"))
        assertTrue(DailyRewardsPlugin.isClaimableButtonLabel("开心收下"))
        assertFalse(DailyRewardsPlugin.isClaimableButtonLabel("已领取"))
        assertFalse(DailyRewardsPlugin.isClaimableButtonLabel("已签到"))
        assertFalse(DailyRewardsPlugin.isClaimableButtonLabel("完成任务后可领取奖励"))
    }
}
