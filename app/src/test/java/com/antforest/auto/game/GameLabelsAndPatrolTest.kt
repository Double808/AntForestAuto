package com.antforest.auto.game

import com.antforest.auto.game.PatrolDecisionEngine.PatrolButton
import com.antforest.auto.game.PatrolDecisionEngine.PatrolDialogDecision
import com.antforest.auto.game.plugins.DailyRewardsPlugin
import com.antforest.auto.vision.BoxBounds
import com.antforest.auto.vision.OcrSubBoxLocator
import com.antforest.auto.vision.OcrTextBox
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
        assertNull(GameLabels.steps(listOf("%2")))

        // 红底角标 ROI 容错：ML Kit 常见误识 %2 / &2 / *2 / 2) 或仅留数字 2
        assertEquals(2, GameLabels.badgeSteps(listOf("%2")))
        assertEquals(2, GameLabels.badgeSteps(listOf("&2")))
        assertEquals(2, GameLabels.badgeSteps(listOf("*2")))
        assertEquals(2, GameLabels.badgeSteps(listOf("2)")))
        assertEquals(3, GameLabels.badgeSteps(listOf("3")))
        assertEquals(0, GameLabels.badgeSteps(listOf("O")))
        assertEquals(4, GameLabels.badgeSteps(listOf("×4")))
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

        val moreJump = PatrolDecisionEngine.decideDialog(
            listOf("去看科普视频", "可得1次巡护机会", "走2000步，兑巡护机会"),
            listOf(PatrolButton("关闭", 0), PatrolButton("继续看", 1)),
            allowMoreStepsJump = true
        )
        assertEquals(PatrolDialogDecision.JumpForMoreSteps(1, "继续看", 0), moreJump)

        val moreClaim = PatrolDecisionEngine.decideDialog(
            listOf("走2000步，兑巡护机会", "可得1次巡护机会"),
            listOf(PatrolButton("关闭", 0), PatrolButton("继续看", 1), PatrolButton("领取", 2))
        )
        assertEquals(PatrolDialogDecision.ClickAction(2, "领取步数:领取"), moreClaim)

        // 2000步兑换巡护机会（按钮为「去兑换」）优先于「去看看」
        val moreRedeem = PatrolDecisionEngine.decideDialog(
            listOf("走2000步，兑巡护机会", "可得1次巡护机会", "去看科普视频"),
            listOf(PatrolButton("关闭", 0), PatrolButton("去兑换", 1), PatrolButton("去看看", 2)),
            allowMoreStepsJump = true,
            allowStepRedeem = true
        )
        assertEquals(PatrolDialogDecision.ClickAction(1, "兑换步数:去兑换"), moreRedeem)

        // 已尝试过的按钮索引跳过，顺延到下一个任务行
        val moreSkipTried = PatrolDecisionEngine.decideDialog(
            listOf("走2000步，兑巡护机会", "可得1次巡护机会", "去看科普视频", "看神奇物种5s"),
            listOf(PatrolButton("关闭", 0), PatrolButton("去兑换", 1), PatrolButton("去看看", 2), PatrolButton("去看看", 3)),
            allowMoreStepsJump = true,
            allowStepRedeem = false,
            skipButtonIndices = setOf(2)
        )
        assertEquals(PatrolDialogDecision.JumpForMoreSteps(3, "去看看", 0), moreSkipTried)

        // 无次数角标的纯「继续巡护」只作为普通弹窗推进，不计为掷骰子消耗
        val bareContinue = PatrolDecisionEngine.decideDialog(
            listOf("发现新事件"),
            listOf(PatrolButton("继续巡护", 0), PatrolButton("关闭", 1))
        )
        assertEquals(PatrolDialogDecision.ClickAction(0, "继续巡护"), bareContinue)
        assertFalse(PatrolDecisionEngine.isMoreStepsDialog(listOf("恭喜获得事件奖励", "15g")))
        assertTrue(PatrolDecisionEngine.isMoreStepsDialog(listOf("走2000步，兑巡护机会", "可得1次巡护机会")))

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

        // 领取新步数后步数增加或 reset() 不应触发假停滞
        val gained = PatrolProgress()
        assertTrue(gained.canRoll(1))
        assertTrue(gained.canRoll(1))
        assertTrue(gained.canRoll(3)) // 赢得/兑换新步数后步数增加，重置停滞计数
        assertTrue(gained.canRoll(2))
        gained.reset()
        assertTrue(gained.canRoll(2))

        // 连续多次无法读取步数仍会安全停止
        val blind = PatrolProgress()
        repeat(3) { assertTrue(blind.canRoll(null)) }
        assertFalse(blind.canRoll(null))
    }

    @Test
    fun dailyRewardsClaimButtonFiltering() {
        assertTrue(DailyRewardsPlugin.isClaimableButtonLabel("立即领取"))
        assertTrue(DailyRewardsPlugin.isClaimableButtonLabel("+40g立即领取"))
        assertTrue(DailyRewardsPlugin.isClaimableButtonLabel("签到"))
        assertTrue(DailyRewardsPlugin.isClaimableButtonLabel("开心收下"))
        assertTrue(DailyRewardsPolicy.isLotteryEntryLabel("去抽奖"))
        assertTrue(DailyRewardsPolicy.isLotteryDrawButtonLabel("立即抽奖"))
        assertTrue(DailyRewardsPolicy.isLotteryDrawButtonLabel("抽一抽"))
        assertFalse(DailyRewardsPolicy.isLotteryDrawButtonLabel("再抽15次必得"))
        assertTrue(DailyRewardsPolicy.isLotteryOverlayOpen(listOf("再抽39次必得", "再抽15次必得")))
        assertFalse(DailyRewardsPlugin.isClaimableButtonLabel("去领取"))
        assertTrue(DailyRewardsPolicy.isJumpClaimButtonLabel("去领取"))
        assertFalse(DailyRewardsPlugin.isClaimableButtonLabel("已领取"))
        assertFalse(DailyRewardsPlugin.isClaimableButtonLabel("已签到"))
        assertFalse(DailyRewardsPlugin.isClaimableButtonLabel("领取成功"))
        assertFalse(DailyRewardsPlugin.isClaimableButtonLabel("返回签到、"))
        assertFalse(DailyRewardsPlugin.isClaimableButtonLabel("完成任务后可领取奖励"))
    }

    @Test
    fun dailyRewardsViewportAndSafeBrowseFiltering() {
        // 过滤屏幕外 height=0 的幽灵按钮 [759,2356][998,2356]
        assertFalse(DailyRewardsPolicy.isVisibleInViewport(759, 2356, 998, 2356, 1080, 2400))
        // 正常可见按钮
        assertTrue(DailyRewardsPolicy.isVisibleInViewport(759, 1391, 998, 1463, 1080, 2400))

        // 放行 去看看 / 逛一逛 / 去参与（含支付宝内、淘宝/闲鱼、玩一玩），仅拦截 去下单 与硬黑名单
        assertTrue(DailyRewardsPolicy.isSafeBrowseTask("逛一逛森林精选会场15秒", "逛一逛"))
        assertTrue(DailyRewardsPolicy.isSafeBrowseTask("去看看公益科普视频", "去看看"))
        assertTrue(DailyRewardsPolicy.isSafeBrowseTask("去神奇鱼塘得能量", "去看看"))
        assertTrue(DailyRewardsPolicy.isAllowedExternalAppTask("去神奇鱼塘得能量"))
        assertTrue(DailyRewardsPolicy.isAllowedExternalAppTask("去神奇鱼搪得能量"))
        assertTrue(DailyRewardsPolicy.isAllowedExternalPackage("com.taobao.idlefish"))
        assertTrue(DailyRewardsPolicy.isAllowedExternalPackage("com.taobao.taobao"))
        assertFalse(DailyRewardsPolicy.isAllowedExternalPackage("com.baidu.searchbox"))
        assertTrue(DailyRewardsPolicy.isAllowedMiuiJumpPrompt(listOf("支付宝想要打开闲鱼")))
        assertFalse(DailyRewardsPolicy.isAllowedMiuiJumpPrompt(listOf("支付宝想要打开百度")))
        assertTrue(DailyRewardsPolicy.isSafeBrowseTask("逛支付宝会员中心", "逛一逛"))
        assertTrue(DailyRewardsPolicy.isSafeBrowseTask("去支付宝红包抢现金", "去看看"))
        assertTrue(DailyRewardsPolicy.isSafeBrowseTask("逛一逛支付宝金豆夺宝", "去看看"))
        assertTrue(DailyRewardsPolicy.isSafeBrowseTask("快乐星期五来啦", "去看看"))
        assertTrue(DailyRewardsPolicy.isSafeBrowseTask("去森林寻宝抽1t能量", "去参与"))
        assertTrue(DailyRewardsPolicy.isTreasureBrowseTask("去森林寻宝抽1t能量"))
        assertEquals(6, DailyRewardsPolicy.parseDwellSeconds("去森林寻宝抽1t能量"))
        assertTrue(DailyRewardsPolicy.isLotteryResultDismissLabel("收下奖励"))
        assertTrue(DailyRewardsPolicy.isLotteryResultDismissLabel("开心收下"))
        assertTrue(DailyRewardsPolicy.isSimilarTaskKey("逛一逛菜乌裹酱", "逛一逛菜鸟裹酱"))
        assertTrue(DailyRewardsPolicy.isSimilarTaskKey("1去淘宝签到领红包", "去淘宝签到领红包"))
        assertFalse(DailyRewardsPolicy.isSimilarTaskKey("逛支付宝会员中心", "逛一逛神奇海洋"))
        assertTrue(DailyRewardsPolicy.isSafeBrowseTask("去淘宝签到领红包", "逛一逛"))
        assertTrue(DailyRewardsPolicy.isAllowedExternalAppTask("去淘宝签到领红包"))
        assertTrue(DailyRewardsPolicy.isSafeBrowseTask("去闲鱼逛一逛得能量", "逛一逛"))
        assertTrue(DailyRewardsPolicy.isAllowedExternalAppTask("去咸鱼看看"))
        assertTrue(DailyRewardsPolicy.isSafeBrowseTask("玩一玩镇邪人", "去看看"))
        assertTrue(DailyRewardsPolicy.isMiniGameTask("玩一玩镇邪人"))
        assertFalse(DailyRewardsPolicy.isSafeBrowseTask("1分起团茶咖美食", "去下单"))
        assertFalse(DailyRewardsPolicy.isSafeBrowseTask("去快手看蚂蚁森林", "去看看"))
        assertFalse(DailyRewardsPolicy.isSafeBrowseTask("去高德逛蚂蚁森林", "去看看"))
        assertFalse(DailyRewardsPolicy.isSafeBrowseTask("去百度看蚂蚁森林", "去看看"))
        assertFalse(DailyRewardsPolicy.isSafeBrowseTask("完成1笔话费充值订单", "去完成"))
        assertFalse(DailyRewardsPolicy.isSafeBrowseTask("去淘宝下单立减", "去看看"))
        assertFalse(DailyRewardsPolicy.isSafeBrowseTask("玩一玩小游戏通过1关", "去看看"))
        assertFalse(DailyRewardsPolicy.isSafeBrowseTask("进入新版保护地巡护", "去看看"))
        assertFalse(DailyRewardsPolicy.isSafeBrowseTask("生活缴费 每笔262g", "去践行"))

        // 停留秒数解析（带 2 秒缓冲；淘宝/闲鱼默认 18s，玩一玩默认 20s）
        assertEquals(17, DailyRewardsPolicy.parseDwellSeconds("浏览15秒得30g能量"))
        assertEquals(12, DailyRewardsPolicy.parseDwellSeconds("逛一逛10s"))
        assertEquals(16, DailyRewardsPolicy.parseDwellSeconds("逛一逛森林精选"))
        assertEquals(18, DailyRewardsPolicy.parseDwellSeconds("去淘宝签到领红包"))
        assertEquals(20, DailyRewardsPolicy.parseDwellSeconds("玩一玩镇邪人"))

        // 任务进度解析
        assertEquals(3 to 15, DailyRewardsPolicy.parseTaskProgress(listOf("我的活力值", "任务进度:", "3", "/", "15")))
    }

    @Test
    fun ocrSubBoxLocatorExtractsKeywordFromMergedRow() {
        val lineBox = BoxBounds(83, 1590, 498, 1626)
        val parts = listOf(
            OcrTextBox("乐", BoxBounds(83, 1590, 118, 1626)),
            OcrTextBox("园", BoxBounds(118, 1590, 152, 1626)),
            OcrTextBox("背", BoxBounds(230, 1590, 268, 1626)),
            OcrTextBox("包", BoxBounds(268, 1590, 306, 1626)),
            OcrTextBox("领", BoxBounds(389, 1590, 420, 1626)),
            OcrTextBox("奖", BoxBounds(420, 1590, 452, 1626)),
            OcrTextBox("励", BoxBounds(452, 1590, 483, 1626))
        )
        val exact = OcrSubBoxLocator.locateKeyword("乐园 背包 领奖励", lineBox, parts, "领奖励")
        assertEquals(BoxBounds(389, 1590, 483, 1626), exact)

        // 无符号明细时按比例切分，中心仍落在右侧「领奖励」区域而非中间「背包」
        val fallback = OcrSubBoxLocator.locateKeyword("乐园 背包 领奖励", lineBox, emptyList(), "领奖励")!!
        assertTrue(fallback.exactCenterX() > 380f)
        assertTrue(fallback.right <= lineBox.right)
    }
}
