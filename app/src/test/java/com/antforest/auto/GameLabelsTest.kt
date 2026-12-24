package com.antforest.auto

import org.junit.Assert.*
import org.junit.Test

class GameLabelsTest {
    @Test fun invitationIsNotAStartButton() {
        val invite = "送好友机会，再来一场能量雨"
        assertTrue(GameLabels.rainInvite(invite))
        assertFalse(GameLabels.rainStart(invite))
        assertFalse(GameLabels.rainInvite("能量雨赠送好友呢称(留空送首"))
        assertTrue(GameLabels.rainStart("再来一场！"))
        assertTrue(GameLabels.rainStart("去开启"))
    }

    @Test fun sendActionIsNotAnInvitationEntry() {
        assertTrue(GameLabels.sendButton("送TA机会"))
        assertFalse(GameLabels.rainInvite("送TA机会"))
        assertFalse(GameLabels.sendButton("已赠送"))
    }

    @Test fun autoStartNeedsLiveTimer() {
        assertTrue(GameLabels.moleRunning(listOf("剩余时间", "00：13")))
        assertFalse(GameLabels.moleRunning(listOf("返回蚂蚁森林")))
        assertFalse(GameLabels.moleRunning(listOf("剩余时间 00:00")))
    }

    @Test fun readCounter() {
        assertEquals(0, GameLabels.steps(listOf("×0")))
        assertEquals(0, GameLabels.steps(listOf("×O")))
        assertEquals(12, GameLabels.steps(listOf("Go!", "x 12")))
        assertNull(GameLabels.steps(listOf("×0", "×1")))
    }

    @Test fun patrolDialogDecisions() {
        // 1) 继续巡护 ×2 -> 直接继续巡护
        val cont = GameLabels.decidePatrolDialog(
            listOf("你发现了", "冬日偶遇"),
            listOf(
                GameLabels.PatrolButton("继续巡护 ×2", 0),
                GameLabels.PatrolButton("关闭", 1)
            )
        )
        assertEquals(GameLabels.PatrolDialogDecision.ContinuePatrol(0, 2), cont)

        // 2) 继续巡护 ×0 -> 步数用完并关闭弹窗
        val exhausted = GameLabels.decidePatrolDialog(
            listOf("恭喜获得事件奖励", "15g"),
            listOf(
                GameLabels.PatrolButton("继续巡护 ×0", 0),
                GameLabels.PatrolButton("关闭", 1)
            )
        )
        assertEquals(GameLabels.PatrolDialogDecision.Exhausted(1), exhausted)

        // 3) 好奇的水鹿 -> 点「追寻踪迹」，绝不点「播放视频」
        val trace = GameLabels.decidePatrolDialog(
            listOf("你发现了", "好奇的水鹿"),
            listOf(
                GameLabels.PatrolButton("播放视频", 0),
                GameLabels.PatrolButton("追寻踪迹", 1)
            )
        )
        assertEquals(GameLabels.PatrolDialogDecision.ClickAction(1, "追寻踪迹"), trace)

        // 4) 恭喜获得巡护伙伴 -> 点「暂不设置」保留原伙伴
        val partner = GameLabels.decidePatrolDialog(
            listOf("恭喜获得巡护伙伴", "高原鼠兔"),
            listOf(
                GameLabels.PatrolButton("暂不设置", 0),
                GameLabels.PatrolButton("设为巡护伙伴", 1)
            )
        )
        assertEquals(GameLabels.PatrolDialogDecision.ClickAction(0, "暂不设置"), partner)

        // 5) 发现新事件 -> 点「跳过」
        val skip = GameLabels.decidePatrolDialog(
            listOf("发现新事件", "发源于心的保护"),
            listOf(GameLabels.PatrolButton("跳过", 0))
        )
        assertEquals(GameLabels.PatrolDialogDecision.ClickAction(0, "跳过"), skip)

        // 6) 更多巡护步数（无免费可领）-> 确认步数用完并关闭
        val moreNoClaim = GameLabels.decidePatrolDialog(
            listOf("去看科普视频", "可得1次巡护机会", "走2000步，兑巡护机会"),
            listOf(
                GameLabels.PatrolButton("关闭", 0),
                GameLabels.PatrolButton("继续看", 1)
            )
        )
        assertEquals(GameLabels.PatrolDialogDecision.Exhausted(0), moreNoClaim)

        // 7) 更多巡护步数（有免费领取）-> 先领取
        val moreClaim = GameLabels.decidePatrolDialog(
            listOf("走2000步，兑巡护机会", "可得1次巡护机会"),
            listOf(
                GameLabels.PatrolButton("关闭", 0),
                GameLabels.PatrolButton("继续看", 1),
                GameLabels.PatrolButton("领取", 2)
            )
        )
        assertEquals(GameLabels.PatrolDialogDecision.ClickAction(2, "领取步数:领取"), moreClaim)

        // 8) 未知弹窗兜底关闭
        val fallback = GameLabels.decidePatrolDialog(
            listOf("未知活动弹窗"),
            listOf(
                GameLabels.PatrolButton("去看看", 0),
                GameLabels.PatrolButton("关闭", 1)
            )
        )
        assertEquals(GameLabels.PatrolDialogDecision.ClickAction(1, "关闭"), fallback)

        // 9) 获得新道具（有暂存位）-> 优先点「暂存道具」，不点关闭触发二次确认
        val stashProp = GameLabels.decidePatrolDialog(
            listOf("获得一个新道具", "遥控步数"),
            listOf(
                GameLabels.PatrolButton("暂存道具", 0),
                GameLabels.PatrolButton("立即使用", 1),
                GameLabels.PatrolButton("关闭", 2)
            )
        )
        assertEquals(GameLabels.PatrolDialogDecision.ClickAction(0, "暂存道具"), stashProp)

        // 10) 获得新道具（无暂存位 / 通知巡护伙伴）-> 点「放弃道具」
        val dropProp = GameLabels.decidePatrolDialog(
            listOf("获得一个新道具", "通知巡护伙伴"),
            listOf(
                GameLabels.PatrolButton("通知巡护伙伴", 0),
                GameLabels.PatrolButton("放弃道具", 1),
                GameLabels.PatrolButton("立即使用", 2)
            )
        )
        assertEquals(GameLabels.PatrolDialogDecision.ClickAction(1, "放弃道具"), dropProp)

        // 11) 确定放弃使用该道具吗 -> 点「放弃道具」确认
        val confirmDrop = GameLabels.decidePatrolDialog(
            listOf("确定放弃使用该道具吗？", "放弃后该道具将失效不可再用"),
            listOf(
                GameLabels.PatrolButton("放弃道具", 0),
                GameLabels.PatrolButton("我再想想", 1),
                GameLabels.PatrolButton("关闭", 2)
            )
        )
        assertEquals(GameLabels.PatrolDialogDecision.ClickAction(0, "放弃道具"), confirmDrop)

        // 12) 匹配到巡护伙伴 / 巡护陷阱已生效 -> 点「跳过」
        val trapSkip = GameLabels.decidePatrolDialog(
            listOf("匹配到巡护伙伴", "巡护陷阱已生效，正在收取TA的能量"),
            listOf(GameLabels.PatrolButton("跳过", 0))
        )
        assertEquals(GameLabels.PatrolDialogDecision.ClickAction(0, "跳过"), trapSkip)
    }

    @Test fun stalledPatrolStopsEvenWithMissingFrames() {
        val p = PatrolProgress()
        repeat(3) { assertTrue(p.canRoll(2)) }
        assertTrue(p.canRoll(1))
        assertTrue(p.canRoll(null))
        assertTrue(p.canRoll(1))
        assertFalse(p.canRoll(1))
        assertFalse(PatrolProgress().canRoll(0))
    }
}
