package com.antforest.auto.game.plugins

import android.content.Context
import android.graphics.Rect
import com.antforest.auto.AutoService
import com.antforest.auto.ai.AiVisionAssistant
import com.antforest.auto.alipay.AlipayPage
import com.antforest.auto.alipay.ForestNavigator
import com.antforest.auto.core.AppLog
import com.antforest.auto.core.Human
import com.antforest.auto.data.DailyStateStore
import com.antforest.auto.game.DailyRewardsPolicy
import com.antforest.auto.vision.OcrItem
import com.antforest.auto.vision.Vision
import kotlinx.coroutines.delay
import kotlin.math.abs

/**
 * M3 日常「领奖励」插件：
 * 1) 确认打开蚂蚁森林「领奖励」抽屉（不盲标完成，未打开面板直接退出保留重试机会）
 * 2) 滚屏领取所有可见视口内的签到/活力值/阶梯奖励（过滤 WebView 屏幕外 height=0 幽灵节点）
 * 3) 借鉴 AntForest-ZhiYao 的安全任务过滤与当日失败黑名单，自动完成安全页内浏览任务
 * 4) 浏览完成后回查抽屉，领取新解锁的任务奖励与阶梯大奖，最后关闭抽屉
 */
object DailyRewardsPlugin {

    private const val MAX_SCROLL_PAGES = 5
    private const val MAX_BROWSE_TASKS_PER_RUN = 22
    private const val MAX_TASK_LOTTERY_DRAWS = 6
    private const val MIUI_SECURITY_PKG = "com.miui.securitycenter"
    private val miuiAllowLabels = setOf("允许", "始终允许", "打开", "继续打开", "确认")

    private data class ActionCandidate(
        val label: String,
        val bounds: Rect
    )

    fun isClaimableButtonLabel(text: String): Boolean =
        DailyRewardsPolicy.isClaimableButtonLabel(text)

    suspend fun run(ctx: Context, svc: AutoService, force: Boolean = false): Int {
        if (!force && DailyStateStore.read(ctx).rewardsDone) {
            AppLog.i("日常领奖励: 今日已完成，跳过")
            return 0
        }

        if (!openDrawer(svc)) {
            AppLog.w("日常领奖励: 未能确认打开「领奖励」面板，本次不标记完成，保留重试机会")
            return 0
        }

        val dm = ctx.resources.displayMetrics
        val screenW = dm.widthPixels
        val screenH = dm.heightPixels

        val beforeProgress = DailyRewardsPolicy.parseTaskProgress(svc.collectTexts(AlipayPage.PKG))
        AppLog.i(
            "日常领奖励: 抽屉已打开" +
                (beforeProgress?.let { "，任务进度=${it.first}/${it.second}" } ?: "")
        )

        var totalClaimed = 0
        var totalBrowseDone = 0
        val lotteryDrawsCounter = IntArray(1)
        val attemptedBrowseKeys = HashSet<String>(DailyStateStore.read(ctx).failedRewardTasks)

        // 支持最多 2 轮：领奖（含任务行抽1次抽奖）后列表可能弹出新任务，自动续做新任务并回查领奖
        for (round in 1..2) {
            if (!ensureInDrawer(svc)) break
            if (round > 1) scrollDrawerToTop(svc, screenW, screenH)

            val preClaimed = claimAllVisibleWithScroll(svc, screenW, screenH, lotteryDrawsCounter)
            totalClaimed += preClaimed

            val browseDone = runSafeBrowseTasks(
                ctx = ctx,
                svc = svc,
                screenW = screenW,
                screenH = screenH,
                attemptedKeys = attemptedBrowseKeys,
                maxRemaining = (MAX_BROWSE_TASKS_PER_RUN - totalBrowseDone).coerceAtLeast(0)
            )
            totalBrowseDone += browseDone

            var postClaimed = 0
            if ((browseDone > 0 || preClaimed > 0) && ensureInDrawer(svc)) {
                scrollDrawerToTop(svc, screenW, screenH)
                postClaimed += claimAllVisibleWithScroll(svc, screenW, screenH, lotteryDrawsCounter)
                postClaimed += tryClaimMilestoneRewards(svc, screenW, screenH)
                totalClaimed += postClaimed
            }

            // 本轮有新领奖（可能解锁新任务）且未达上限时，继续第 2 轮查漏补缺
            val unlockedMore = (preClaimed + postClaimed) > 0 && totalBrowseDone < MAX_BROWSE_TASKS_PER_RUN
            if (!unlockedMore) break
            AppLog.i("日常领奖励: 第 $round 轮领取 ${preClaimed + postClaimed} 项，检查是否弹出新任务")
        }

        val afterProgress = DailyRewardsPolicy.parseTaskProgress(svc.collectTexts(AlipayPage.PKG))
        val drawerIntact = isDrawerOpen(svc)
        closeDrawer(svc)

        if (drawerIntact || totalClaimed > 0 || totalBrowseDone > 0) {
            DailyStateStore.markRewards(ctx)
            AppLog.i(
                "日常领奖励: 本轮完成，共领取 $totalClaimed 项，完成浏览任务 $totalBrowseDone 个，任务抽奖 ${lotteryDrawsCounter[0]} 次" +
                    (afterProgress?.let { "，任务进度=${it.first}/${it.second}" } ?: "")
            )
        } else {
            AppLog.w("日常领奖励: 抽屉中途丢失且本轮未完成任何项目，不标记完成并保留重试机会")
        }
        return totalClaimed
    }

    /** 确认「领奖励」抽屉是否处于打开状态。 */
    internal fun isDrawerOpen(svc: AutoService): Boolean {
        if (svc.activePackage() != AlipayPage.PKG) return false
        if (DailyRewardsPolicy.isLotteryOverlayOpen(svc.collectTexts(AlipayPage.PKG))) return false
        val closeBtn = svc.findNode(AlipayPage.PKG) { n ->
            n.contentDescription?.toString()?.contains("关闭奖励弹窗") == true
        }
        if (closeBtn != null && closeBtn.second.width() > 10 && closeBtn.second.height() > 10) return true
        return DailyRewardsPolicy.isRewardsDrawerOpen(svc.collectTexts(AlipayPage.PKG))
    }

    /** 从森林首页点击「领奖励」并轮询确认抽屉已弹出。 */
    internal suspend fun openDrawer(svc: AutoService): Boolean {
        if (isDrawerOpen(svc)) return true

        val clicked = clickEntryFromHome(svc)
        if (!clicked) return false

        val deadline = System.currentTimeMillis() + 4500L
        while (System.currentTimeMillis() < deadline) {
            delay(450)
            if (isDrawerOpen(svc)) {
                Human.sleep(500, 800)
                return true
            }
        }
        return false
    }

    private suspend fun clickEntryFromHome(svc: AutoService): Boolean {
        // 1) 优先查控件树节点
        val node = svc.findNode(AlipayPage.PKG) { n ->
            val label = n.text?.toString()?.trim().orEmpty().ifEmpty { n.contentDescription?.toString()?.trim().orEmpty() }
            label == "领奖励" && n.isVisibleToUser
        }
        if (node != null && node.second.width() > 20 && node.second.height() > 15 && node.second.top > 300) {
            AppLog.i("日常领奖励: 节点点击「领奖励」@ ${node.second.toShortString()}")
            return Human.tapRect(svc, node.second)
        }

        // 2) OCR 精确扫描中下半屏（提取「领奖励」子串框，防止与左侧「乐园 / 背包」合并点偏）
        val bmp = svc.screenshot() ?: return false
        return try {
            val w = bmp.width
            val h = bmp.height
            val roi = Rect(0, (h * 0.50f).toInt(), w, (h * 0.85f).toInt())
            val hit = Vision.findOcrExact(bmp, roi, "领奖励")
            if (hit != null) {
                AppLog.i("日常领奖励: OCR 点击「领奖励」(${hit.text}) @ ${hit.bounds.toShortString()}")
                Human.tapRect(svc, hit.bounds)
            } else {
                AppLog.w("日常领奖励: 首页未识别到「领奖励」入口")
                false
            }
        } finally {
            bmp.recycle()
        }
    }

    /** 逐屏扫描可见视口内的可领奖按钮及任务行「去抽奖」按钮并处理（最多滚屏 MAX_SCROLL_PAGES 次）。 */
    private suspend fun claimAllVisibleWithScroll(
        svc: AutoService,
        screenW: Int,
        screenH: Int,
        lotteryDrawsCounter: IntArray
    ): Int {
        var claimed = 0
        var lastSignature = ""
        val attemptedLotteryKeys = HashSet<String>()

        for (page in 0..MAX_SCROLL_PAGES) {
            if (!ensureInDrawer(svc)) break

            var pageClicks = 0
            var lastClickedKey = ""
            var samePosStreak = 0
            while (pageClicks < 8 && ensureInDrawer(svc)) {
                dismissPopupIfAny(svc, screenW, screenH)
                val claimTarget = findVisibleClaimButton(svc, screenW, screenH)
                val lotteryTarget = if (claimTarget == null && lotteryDrawsCounter[0] < MAX_TASK_LOTTERY_DRAWS) {
                    findVisibleTaskLotteryButton(svc, screenW, screenH, page, attemptedLotteryKeys)
                } else null
                val target = claimTarget ?: lotteryTarget ?: break
                val isTaskLottery = claimTarget == null

                val posKey = "${target.label}@${target.bounds.left},${target.bounds.top}"
                if (posKey == lastClickedKey) {
                    samePosStreak++
                    if (samePosStreak >= 2) {
                        AppLog.i("日常领奖励: 按钮 [${target.label}] 连续点击无变化，跳过当前位置")
                        break
                    }
                } else {
                    lastClickedKey = posKey
                    samePosStreak = 0
                }

                if (isTaskLottery) {
                    attemptedLotteryKeys += "p$page@${target.bounds.top / 80}"
                    AppLog.i("日常领奖励: 点击任务行抽奖 [${target.label}] @ ${target.bounds.toShortString()}")
                } else {
                    AppLog.i("日常领奖励: 点击领奖 [${target.label}] @ ${target.bounds.toShortString()}")
                }
                if (!Human.tapRect(svc, target.bounds)) break
                claimed++
                pageClicks++
                Human.sleep(1200, 1650)

                // 若点击「立即领取」(如淘宝/玩一玩抽1次) 或任务行「去抽奖」弹出了抽奖浮层，自动完成本次单抽并收下奖励
                if (isTaskLottery || DailyRewardsPolicy.isLotteryOverlayOpen(svc.collectTexts(AlipayPage.PKG))) {
                    if (lotteryDrawsCounter[0] < MAX_TASK_LOTTERY_DRAWS &&
                        completeSingleTaskLotteryDraw(svc, screenW, screenH, lotteryDrawsCounter)
                    ) {
                        continue
                    }
                }

                if (!isDrawerOpen(svc)) {
                    recoverToDrawer(svc)
                    if (!isDrawerOpen(svc)) break
                    continue
                }
                dismissPopupIfAny(svc, screenW, screenH)
                if (!isDrawerOpen(svc)) {
                    recoverToDrawer(svc)
                }
            }

            if (!isDrawerOpen(svc)) break
            if (isAtDrawerBottom(svc, screenH)) {
                AppLog.i("日常领奖励: 领奖扫描已达抽屉底部 (第 ${page + 1} 屏)")
                break
            }

            val sig = buildVisibleButtonsSignature(svc, screenW, screenH)
            if (page > 0 && sig.isNotEmpty() && sig == lastSignature) {
                break
            }
            lastSignature = sig

            if (page < MAX_SCROLL_PAGES) {
                Human.swipe(svc, screenW * 0.5f, screenH * 0.80f, screenW * 0.5f, screenH * 0.32f, 280, 420)
                Human.sleep(750, 1050)
            }
        }
        return claimed
    }

    /** 查找任务列表行内的「去抽奖」按钮（严格排除顶部「森林寻宝 xN」卡片，仅匹配右侧任务列按钮）。 */
    private fun findVisibleTaskLotteryButton(
        svc: AutoService,
        screenW: Int,
        screenH: Int,
        page: Int,
        attemptedKeys: Set<String>
    ): ActionCandidate? {
        val headerVisible = svc.findNode(AlipayPage.PKG) { n ->
            n.text?.toString()?.contains("我的活力值") == true
        }?.second?.let { it.top in 200..(screenH / 2) && it.height() > 15 } == true
        val minTop = if (headerVisible) (screenH * 0.42f).toInt() else (screenH * 0.21f).toInt()

        val nodes = svc.findAllNodes(AlipayPage.PKG, limit = 80) { n ->
            val label = n.text?.toString()?.trim().orEmpty()
            DailyRewardsPolicy.isLotteryEntryLabel(label)
        }
        val match = nodes.firstOrNull { (_, r) ->
            val rowKey = "p$page@${r.top / 80}"
            rowKey !in attemptedKeys &&
                r.left >= (screenW * 0.65f).toInt() &&
                r.top >= minTop &&
                DailyRewardsPolicy.isVisibleInViewport(r.left, r.top, r.right, r.bottom, screenW, screenH)
        } ?: return null
        return ActionCandidate(match.first.text?.toString()?.trim().orEmpty(), match.second)
    }

    /**
     * 处理任务触发的抽奖浮层：只抽 1 次（不消耗用户存量次数），关闭结果弹窗并返回「领奖励」抽屉。
     */
    private suspend fun completeSingleTaskLotteryDraw(
        svc: AutoService,
        screenW: Int,
        screenH: Int,
        lotteryDrawsCounter: IntArray
    ): Boolean {
        val deadline = System.currentTimeMillis() + 2600L
        while (System.currentTimeMillis() < deadline) {
            if (DailyRewardsPolicy.isLotteryOverlayOpen(svc.collectTexts(AlipayPage.PKG))) break
            delay(350)
        }
        if (svc.activePackage() != AlipayPage.PKG) return false
        if (!DailyRewardsPolicy.isLotteryOverlayOpen(svc.collectTexts(AlipayPage.PKG))) {
            return isDrawerOpen(svc)
        }

        val drawBtn = findLotteryDrawButton(svc, screenW, screenH)
        if (drawBtn == null) {
            AppLog.w("日常领奖励: 检测到抽奖浮层但未找到单次抽奖按钮，返回抽屉")
            closeLotteryOverlayToDrawer(svc)
            return false
        }

        lotteryDrawsCounter[0]++
        AppLog.i("日常领奖励: 抽奖浮层点击 [${drawBtn.label}] @ ${drawBtn.bounds.toShortString()} (第 ${lotteryDrawsCounter[0]} 次)")
        if (!Human.tapRect(svc, drawBtn.bounds)) {
            closeLotteryOverlayToDrawer(svc)
            return false
        }

        // 等待转盘/开奖动画结束，再关闭结果弹窗（「收下奖励 / 开心收下 / 我知道了」）
        Human.sleep(3800, 4600)
        dismissLotteryResultPopup(svc, screenW, screenH)
        Human.sleep(900, 1300)
        // 若结果弹得略晚，补查一次
        if (!isDrawerOpen(svc)) {
            dismissLotteryResultPopup(svc, screenW, screenH)
        }
        closeLotteryOverlayToDrawer(svc)
        return true
    }

    private suspend fun findLotteryDrawButton(svc: AutoService, screenW: Int, screenH: Int): ActionCandidate? {
        val node = svc.findNode(AlipayPage.PKG) { n ->
            val label = n.text?.toString()?.trim().orEmpty()
                .ifEmpty { n.contentDescription?.toString()?.trim().orEmpty() }
            DailyRewardsPolicy.isLotteryDrawButtonLabel(label)
        }
        if (node != null && DailyRewardsPolicy.isVisibleInViewport(
                node.second.left, node.second.top, node.second.right, node.second.bottom, screenW, screenH
            )
        ) {
            val label = node.first.text?.toString()?.trim().orEmpty()
                .ifEmpty { node.first.contentDescription?.toString()?.trim().orEmpty() }
            return ActionCandidate(label, node.second)
        }

        val bmp = svc.screenshot() ?: return null
        return try {
            val roi = Rect(
                (bmp.width * 0.15f).toInt(),
                (bmp.height * 0.45f).toInt(),
                (bmp.width * 0.85f).toInt(),
                (bmp.height * 0.88f).toInt()
            )
            val hit = Vision.ocr(bmp, roi).firstOrNull { item ->
                DailyRewardsPolicy.isLotteryDrawButtonLabel(item.text)
            }
            hit?.let { ActionCandidate(it.text.trim(), it.bounds) }
        } finally {
            bmp.recycle()
        }
    }

    private suspend fun dismissLotteryResultPopup(svc: AutoService, screenW: Int, screenH: Int): Boolean {
        val node = svc.findNode(AlipayPage.PKG) { n ->
            val label = n.text?.toString()?.trim().orEmpty()
                .ifEmpty { n.contentDescription?.toString()?.trim().orEmpty() }
            DailyRewardsPolicy.isLotteryResultDismissLabel(label)
        }
        if (node != null && DailyRewardsPolicy.isVisibleInViewport(
                node.second.left, node.second.top, node.second.right, node.second.bottom, screenW, screenH
            )
        ) {
            val label = node.first.text?.toString()?.trim().orEmpty()
                .ifEmpty { node.first.contentDescription?.toString()?.trim().orEmpty() }
            AppLog.i("日常领奖励: 关闭抽奖结果弹窗 [$label] @ ${node.second.toShortString()}")
            Human.tapRect(svc, node.second)
            Human.sleep(800, 1200)
            return true
        }

        val bmp = svc.screenshot() ?: return false
        return try {
            val roi = Rect(
                (bmp.width * 0.18f).toInt(),
                (bmp.height * 0.48f).toInt(),
                (bmp.width * 0.82f).toInt(),
                (bmp.height * 0.88f).toInt()
            )
            val hit = Vision.ocr(bmp, roi).firstOrNull { item ->
                DailyRewardsPolicy.isLotteryResultDismissLabel(item.text)
            }
            if (hit != null) {
                AppLog.i("日常领奖励: OCR 关闭抽奖结果弹窗 [${hit.text.trim()}] @ ${hit.bounds.toShortString()}")
                Human.tapRect(svc, hit.bounds)
                Human.sleep(800, 1200)
                true
            } else false
        } finally {
            bmp.recycle()
        }
    }

    private suspend fun closeLotteryOverlayToDrawer(svc: AutoService) {
        repeat(2) {
            if (isDrawerOpen(svc)) return
            if (svc.activePackage() != AlipayPage.PKG) return
            svc.back()
            Human.sleep(900, 1300)
        }
    }

    /** 查找当前可见视口内可领奖按钮（控件树放宽 isClickable + 右侧列 OCR 兜底）。 */
    private suspend fun findVisibleClaimButton(
        svc: AutoService,
        screenW: Int,
        screenH: Int
    ): ActionCandidate? {
        val nodes = svc.findAllNodes(AlipayPage.PKG, limit = 120) { n ->
            val label = n.text?.toString()?.trim().orEmpty().ifEmpty { n.contentDescription?.toString()?.trim().orEmpty() }
            DailyRewardsPolicy.isClaimableButtonLabel(label)
        }
        val visibleNode = nodes.firstOrNull { (_, r) ->
            DailyRewardsPolicy.isVisibleInViewport(r.left, r.top, r.right, r.bottom, screenW, screenH)
        }
        if (visibleNode != null) {
            val label = visibleNode.first.text?.toString()?.trim().orEmpty()
                .ifEmpty { visibleNode.first.contentDescription?.toString()?.trim().orEmpty() }
            return ActionCandidate(label, visibleNode.second)
        }

        // OCR 兜底右侧按钮列
        val bmp = svc.screenshot() ?: return null
        return try {
            val roi = Rect(
                (bmp.width * 0.62f).toInt(),
                (bmp.height * 0.18f).toInt(),
                bmp.width,
                bmp.height - 60
            )
            val hit = Vision.ocr(bmp, roi).firstOrNull { item ->
                (DailyRewardsPolicy.isClaimableButtonLabel(item.text)) &&
                    DailyRewardsPolicy.isVisibleInViewport(
                        item.bounds.left,
                        item.bounds.top,
                        item.bounds.right,
                        item.bounds.bottom,
                        bmp.width,
                        bmp.height
                    )
            }
            hit?.let { ActionCandidate(it.text.trim(), it.bounds) }
        } finally {
            bmp.recycle()
        }
    }

    /** 滚回抽屉顶部后，逐屏挑选白名单内的安全页内浏览任务执行。 */
    private suspend fun runSafeBrowseTasks(
        ctx: Context,
        svc: AutoService,
        screenW: Int,
        screenH: Int,
        attemptedKeys: MutableSet<String>,
        maxRemaining: Int
    ): Int {
        if (maxRemaining <= 0 || !ensureInDrawer(svc)) return 0
        scrollDrawerToTop(svc, screenW, screenH)

        var completed = 0

        for (page in 0..4) {
            if (completed >= maxRemaining) break
            if (!ensureInDrawer(svc)) {
                AppLog.w("日常领奖励: 浏览任务阶段抽屉丢失，尝试 AI/森林导航恢复抽屉")
                AiVisionAssistant.recoverScreen(ctx, svc, "关闭无关弹窗并返回蚂蚁森林「领奖励」抽屉")
                Human.sleep(900, 1300)
                if (!isDrawerOpen(svc) && !(ForestNavigator.openOwnForest(ctx, svc).entered && openDrawer(svc))) break
            }

            var madeProgressOnPage = true
            var pageGuard = 0
            while (madeProgressOnPage && pageGuard < 8 && completed < maxRemaining && ensureInDrawer(svc)) {
                madeProgressOnPage = false
                pageGuard++

                val candidates = findVisibleBrowseButtons(svc, screenW, screenH)
                if (candidates.isEmpty()) break

                // 若已配置 AI 视觉网关且开启，默认优先由 VLM 结合原图精准挑选安全任务（免受 OCR 错字干扰）
                if (AiVisionAssistant.isEnabledAndReady(ctx)) {
                    when (val outcome = AiVisionAssistant.pickDailyRewardTask(
                        ctx = ctx,
                        svc = svc,
                        buttons = candidates.map { it.label to it.bounds },
                        attemptedKeys = attemptedKeys
                    )) {
                        is AiVisionAssistant.RewardPickOutcome.NoneOnPage -> break
                        is AiVisionAssistant.RewardPickOutcome.Picked -> {
                            val pick = outcome.pick
                            val cand = candidates.getOrNull(pick.id - 1)
                            val title = pick.title.ifBlank { cand?.label.orEmpty() }
                            val taskKey = DailyRewardsPolicy.normalizeTaskKey(title)
                            if (cand != null && taskKey.isNotEmpty() &&
                                attemptedKeys.none { DailyRewardsPolicy.isSimilarTaskKey(it, taskKey) }
                            ) {
                                attemptedKeys += taskKey
                                val ok = executeSingleBrowseTask(
                                    ctx = ctx,
                                    svc = svc,
                                    cand = cand,
                                    title = title,
                                    taskKey = taskKey,
                                    screenW = screenW,
                                    screenH = screenH,
                                    aiOverride = pick
                                )
                                if (ok) completed++
                                madeProgressOnPage = true
                                continue
                            }
                        }
                        AiVisionAssistant.RewardPickOutcome.Unavailable -> Unit // 无缝降级至本地 OCR 规则
                    }
                }

                val titleItems = scanLeftCardTitles(svc, screenW, screenH)
                for (cand in candidates) {
                    val matchedTitle = matchTitleForButton(cand.bounds, titleItems)
                    val taskKey = DailyRewardsPolicy.normalizeTaskKey(matchedTitle)
                    if (taskKey.isEmpty() || attemptedKeys.any { DailyRewardsPolicy.isSimilarTaskKey(it, taskKey) }) continue

                    if (!DailyRewardsPolicy.isSafeBrowseTask(matchedTitle, cand.label)) {
                        AppLog.i("日常领奖励: 跳过非安全/不支持任务 [$matchedTitle] (${cand.label})")
                        attemptedKeys += taskKey
                        continue
                    }

                    attemptedKeys += taskKey
                    val ok = executeSingleBrowseTask(ctx, svc, cand, matchedTitle, taskKey, screenW, screenH)
                    if (ok) {
                        completed++
                    }
                    // 无论单条任务成功或失败（已写入 attemptedKeys 防重），均重扫当前屏继续处理同屏剩余任务
                    madeProgressOnPage = true
                    break // 返回抽屉后重新扫描坐标，避免列表重排导致坐标错位
                }
            }

            if (completed >= maxRemaining || isAtDrawerBottom(svc, screenH)) break
            if (page < 4 && ensureInDrawer(svc)) {
                Human.swipe(svc, screenW * 0.5f, screenH * 0.78f, screenW * 0.5f, screenH * 0.34f, 280, 420)
                Human.sleep(750, 1050)
            }
        }
        return completed
    }

    private suspend fun executeSingleBrowseTask(
        ctx: Context,
        svc: AutoService,
        cand: ActionCandidate,
        title: String,
        taskKey: String,
        screenW: Int,
        screenH: Int,
        aiOverride: com.antforest.auto.ai.AiVisionPolicy.RewardTaskPick? = null
    ): Boolean {
        val allowExternal = aiOverride?.isExternal ?: DailyRewardsPolicy.isAllowedExternalAppTask(title)
        val isMiniGame = aiOverride?.isMiniGame ?: DailyRewardsPolicy.isMiniGameTask(title)
        val isTreasureBrowse = aiOverride?.isTreasure ?: DailyRewardsPolicy.isTreasureBrowseTask(title)
        val quietDwell = isMiniGame || isTreasureBrowse
        val dwellSec = aiOverride?.dwellSeconds ?: DailyRewardsPolicy.parseDwellSeconds(title)
        val tag = when {
            allowExternal -> "外跳任务(淘宝/闲鱼)"
            isMiniGame -> "玩一玩小游戏"
            isTreasureBrowse -> "森林寻宝进页任务"
            else -> "浏览任务"
        }
        AppLog.i("日常领奖励: 执行$tag [$title] (${cand.label})，预计停留 ${dwellSec}s")
        if (!Human.tapRect(svc, cand.bounds)) return false
        Human.sleep(2000, 2600)

        // 处理 MIUI 安全中心外跳确认框：淘宝/闲鱼任务点击「允许」放行，其它任务按返回拦截并拉黑
        if (svc.activePackage() == MIUI_SECURITY_PKG) {
            val miuiAllowed = allowExternal ||
                DailyRewardsPolicy.isAllowedMiuiJumpPrompt(svc.collectTexts(MIUI_SECURITY_PKG))
            if (miuiAllowed) {
                val allowed = allowMiuiJumpPrompt(svc)
                AppLog.i("日常领奖励: [$title] 检测到 MIUI 外跳确认框，点击允许=$allowed")
                if (!allowed) {
                    DailyStateStore.markRewardTaskFailed(ctx, taskKey)
                    dismissMiuiJumpPrompt(svc)
                    recoverToDrawer(svc)
                    return false
                }
                Human.sleep(2200, 2800)
            } else {
                AppLog.w("日常领奖励: 任务 [$title] 触发未授权外跳拦截弹窗，拉黑今日")
                dismissMiuiJumpPrompt(svc)
                DailyStateStore.markRewardTaskFailed(ctx, taskKey)
                recoverToDrawer(svc)
                return false
            }
        }

        // 若已经跳出支付宝：淘宝/闲鱼任务（含实际跳入淘宝/闲鱼包名）允许停留，其它外部应用拉黑并返回
        val activePkg = svc.activePackage()
        if (activePkg != AlipayPage.PKG) {
            if (!allowExternal && !DailyRewardsPolicy.isAllowedExternalPackage(activePkg)) {
                AppLog.w("日常领奖励: 任务 [$title] 跳出支付宝 ($activePkg)，拉黑今日并恢复")
                DailyStateStore.markRewardTaskFailed(ctx, taskKey)
                ForestNavigator.openOwnForest(ctx, svc)
                openDrawer(svc)
                return false
            }
            AppLog.i("日常领奖励: [$title] 已跳转至外部应用 ($activePkg)，停留 ${dwellSec}s 后返回领取")
        }

        // 若仍停留在领奖励抽屉内，说明点击未跳转或需要人工条件
        if (activePkg == AlipayPage.PKG && isDrawerOpen(svc)) {
            AppLog.w("日常领奖励: 点击 [$title] 后未离开抽屉，拉黑今日")
            DailyStateStore.markRewardTaskFailed(ctx, taskKey)
            return false
        }

        // 停留 dwellSec 秒：浏览/外跳任务轻滑保持活跃，小游戏安静挂机避免误触
        val endAt = System.currentTimeMillis() + dwellSec * 1000L
        var swipes = 0
        var loggedExternalJump = activePkg != AlipayPage.PKG
        while (System.currentTimeMillis() < endAt) {
            val curPkg = svc.activePackage()
            if (curPkg == MIUI_SECURITY_PKG) {
                val miuiAllowed = allowExternal ||
                    DailyRewardsPolicy.isAllowedMiuiJumpPrompt(svc.collectTexts(MIUI_SECURITY_PKG))
                if (miuiAllowed) {
                    allowMiuiJumpPrompt(svc)
                } else {
                    AppLog.w("日常领奖励: 任务 [$title] 停留期间触发未授权外跳确认框，拉黑今日")
                    dismissMiuiJumpPrompt(svc)
                    DailyStateStore.markRewardTaskFailed(ctx, taskKey)
                    recoverToDrawer(svc)
                    return false
                }
            } else if (curPkg != AlipayPage.PKG) {
                if (!allowExternal && !DailyRewardsPolicy.isAllowedExternalPackage(curPkg)) {
                    AppLog.w("日常领奖励: 任务 [$title] 停留期间跳出支付宝 ($curPkg)，拉黑今日并恢复")
                    DailyStateStore.markRewardTaskFailed(ctx, taskKey)
                    ForestNavigator.openOwnForest(ctx, svc)
                    openDrawer(svc)
                    return false
                } else if (!loggedExternalJump) {
                    loggedExternalJump = true
                    AppLog.i("日常领奖励: [$title] 已跳转至允许的外部应用 ($curPkg)，继续停留领取")
                }
            }
            val remain = endAt - System.currentTimeMillis()
            if (!quietDwell && swipes < 2 && remain > 3500L) {
                Human.swipe(svc, screenW * 0.5f, screenH * 0.70f, screenW * 0.5f, screenH * 0.42f, 260, 380)
                swipes++
            }
            delay(minOf(3200L, remain.coerceAtLeast(300L)))
        }

        // 停留结束，返回「领奖励」抽屉（小游戏优先点小程序右上角「关闭」，外跳 App 直接用蚂蚁森林 Scheme 切回）
        val jumpedOutside = svc.activePackage() != AlipayPage.PKG
        val backOk = when {
            jumpedOutside -> {
                AppLog.i("日常领奖励: [$title] 停留结束，切回蚂蚁森林领奖励")
                ForestNavigator.openOwnForest(ctx, svc).entered && openDrawer(svc)
            }
            isMiniGame -> {
                closeMiniProgramOverlayIfPresent(svc, screenW, screenH)
                recoverToDrawer(svc) || (ForestNavigator.openOwnForest(ctx, svc).entered && openDrawer(svc))
            }
            else -> {
                recoverToDrawer(svc) || (ForestNavigator.openOwnForest(ctx, svc).entered && openDrawer(svc))
            }
        }
        if (!backOk) {
            AppLog.w("日常领奖励: 任务 [$title] 返回抽屉失败")
        }
        return true
    }

    /** 查找当前可见视口内右侧列的浏览行动按钮。 */
    private fun findVisibleBrowseButtons(
        svc: AutoService,
        screenW: Int,
        screenH: Int
    ): List<ActionCandidate> {
        val nodes = svc.findAllNodes(AlipayPage.PKG, limit = 80) { n ->
            val label = n.text?.toString()?.trim().orEmpty()
            DailyRewardsPolicy.isBrowseActionButtonLabel(label)
        }
        return nodes.mapNotNull { (n, r) ->
            if (r.left >= (screenW * 0.60f).toInt() &&
                r.top >= (screenH * 0.21f).toInt() &&
                DailyRewardsPolicy.isVisibleInViewport(r.left, r.top, r.right, r.bottom, screenW, screenH)
            ) {
                ActionCandidate(n.text?.toString()?.trim().orEmpty(), r)
            } else null
        }.sortedBy { it.bounds.top }
    }

    /** 扫描抽屉左侧任务标题区的 OCR 文本（卡片标题节点 text 为空，必须通过 OCR 识别）。 */
    private suspend fun scanLeftCardTitles(
        svc: AutoService,
        screenW: Int,
        screenH: Int
    ): List<OcrItem> {
        val bmp = svc.screenshot() ?: return emptyList()
        return try {
            val roi = Rect(
                (bmp.width * 0.16f).toInt(),
                (bmp.height * 0.20f).toInt(),
                (bmp.width * 0.72f).toInt(),
                bmp.height - 60
            )
            Vision.ocr(bmp, roi)
        } finally {
            bmp.recycle()
        }
    }

    /** 将右侧按钮按纵向中心距离匹配到同行卡片的左侧标题（合并同一卡片的主副标题）。 */
    private fun matchTitleForButton(btnRect: Rect, items: List<OcrItem>): String {
        val cy = btnRect.centerY()
        val matched = items
            .filter { abs(it.bounds.centerY() - cy) <= 115 }
            .sortedBy { it.bounds.top }
            .map { it.text.trim() }
            .filter { it.isNotEmpty() }
        return matched.joinToString(" ")
    }

    /** 尝试点击顶部已解锁的阶梯累计奖励（如「+40g完成5个」）。 */
    private suspend fun tryClaimMilestoneRewards(
        svc: AutoService,
        screenW: Int,
        screenH: Int
    ): Int {
        val progress = DailyRewardsPolicy.parseTaskProgress(svc.collectTexts(AlipayPage.PKG)) ?: return 0
        if (progress.first < 5) return 0
        val milestones = svc.findAllNodes(AlipayPage.PKG, limit = 20) { n ->
            val t = n.text?.toString()?.trim().orEmpty()
            t.contains("完成5个") || t.contains("完成10个") || t.contains("完成15个")
        }.filter { (_, r) ->
            DailyRewardsPolicy.isVisibleInViewport(r.left, r.top, r.right, r.bottom, screenW, screenH)
        }
        var claimed = 0
        for ((node, rect) in milestones) {
            val t = node.text?.toString()?.trim().orEmpty()
            val need = when {
                t.contains("15") -> 15
                t.contains("10") -> 10
                else -> 5
            }
            if (progress.first >= need) {
                AppLog.i("日常领奖励: 尝试领取阶梯奖励 [$t] @ ${rect.toShortString()}")
                Human.tapRect(svc, rect)
                claimed++
                Human.sleep(900, 1300)
                dismissPopupIfAny(svc, screenW, screenH)
            }
        }
        return claimed
    }

    private suspend fun dismissPopupIfAny(svc: AutoService, screenW: Int, screenH: Int) {
        val popup = svc.findNode(AlipayPage.PKG) { n ->
            val label = n.text?.toString()?.trim().orEmpty()
            DailyRewardsPolicy.isPopupDismissLabel(label)
        }
        if (popup != null &&
            DailyRewardsPolicy.isVisibleInViewport(
                popup.second.left,
                popup.second.top,
                popup.second.right,
                popup.second.bottom,
                screenW,
                screenH
            )
        ) {
            AppLog.i("日常领奖励: 关闭收奖弹窗 [${popup.first.text}]")
            Human.tapRect(svc, popup.second)
            Human.sleep(650, 950)
        }
    }

    internal suspend fun scrollDrawerToTop(svc: AutoService, screenW: Int, screenH: Int) {
        repeat(3) {
            if (!isDrawerOpen(svc)) return
            val hasTop = svc.findNode(AlipayPage.PKG) { n ->
                n.text?.toString()?.contains("我的活力值") == true
            }?.second?.let { it.top in 200..(screenH / 2) && it.height() > 15 } == true
            if (hasTop) return
            Human.swipe(svc, screenW * 0.5f, screenH * 0.40f, screenW * 0.5f, screenH * 0.85f, 240, 340)
            Human.sleep(600, 850)
        }
    }

    private fun isAtDrawerBottom(svc: AutoService, screenH: Int): Boolean {
        val endNode = svc.findNode(AlipayPage.PKG) { n ->
            val t = n.text?.toString().orEmpty()
            t.contains("更多任务，敬请期待") || t.contains("已经到底")
        } ?: return false
        return endNode.second.height() > 10 && endNode.second.bottom <= screenH - 20
    }

    private fun buildVisibleButtonsSignature(svc: AutoService, screenW: Int, screenH: Int): String =
        svc.findAllNodes(AlipayPage.PKG, limit = 40) { n ->
            val t = n.text?.toString()?.trim().orEmpty()
            t.isNotEmpty() && t.length <= 6
        }.filter { (_, r) ->
            r.left >= (screenW * 0.60f).toInt() &&
                DailyRewardsPolicy.isVisibleInViewport(r.left, r.top, r.right, r.bottom, screenW, screenH)
        }.joinToString("|") { (n, r) -> "${n.text}@${r.top / 40}" }

    private suspend fun ensureInDrawer(svc: AutoService): Boolean {
        if (isDrawerOpen(svc)) return true
        return recoverToDrawer(svc)
    }

    private suspend fun recoverToDrawer(svc: AutoService): Boolean {
        repeat(3) {
            if (isDrawerOpen(svc)) return true
            if (svc.activePackage() != AlipayPage.PKG) {
                dismissMiuiJumpPrompt(svc)
                if (svc.activePackage() != AlipayPage.PKG) return false
            }
            if (DailyRewardsPolicy.isLotteryOverlayOpen(svc.collectTexts(AlipayPage.PKG))) {
                svc.back()
                Human.sleep(1000, 1400)
                if (isDrawerOpen(svc)) return true
                return@repeat
            }
            val title = ForestNavigator.readPageTitle(svc)
            if (AlipayPage.isOwnForestTitle(title) && !isDrawerOpen(svc)) {
                if (openDrawer(svc)) return true
                // 标题仍为「蚂蚁森林」但首页未找到「领奖励」，可能被背包等二级弹窗遮挡，按返回关闭后再试
            }
            svc.back()
            Human.sleep(1000, 1400)
            if (isDrawerOpen(svc)) return true
        }
        return isDrawerOpen(svc)
    }

    /** 点击 MIUI 安全中心外跳确认框的「允许」按钮（用于已安装的淘宝/闲鱼任务）。 */
    private suspend fun allowMiuiJumpPrompt(svc: AutoService): Boolean {
        if (svc.activePackage() != MIUI_SECURITY_PKG) return false
        val allowBtn = svc.findNode(MIUI_SECURITY_PKG) { n ->
            val t = n.text?.toString()?.trim().orEmpty()
            t in miuiAllowLabels && n.isVisibleToUser
        }
        if (allowBtn != null && allowBtn.second.width() > 20 && allowBtn.second.height() > 15) {
            return Human.tapRect(svc, allowBtn.second)
        }
        return false
    }

    /** 拦截 MIUI 安全中心任意“支付宝想要打开 XXX”外跳确认框。 */
    private suspend fun dismissMiuiJumpPrompt(svc: AutoService): Boolean {
        if (ForestNavigator.dismissTaobaoPrompt(svc)) return true
        if (svc.activePackage() != MIUI_SECURITY_PKG) return false
        AppLog.w("日常领奖励: 检测到 MIUI 外跳确认框，按返回拦截")
        svc.back()
        Human.sleep(900, 1200)
        return true
    }

    internal suspend fun closeDrawer(svc: AutoService) {
        if (!isDrawerOpen(svc)) return
        val closeBtn = svc.findNode(AlipayPage.PKG) { n ->
            n.contentDescription?.toString()?.contains("关闭奖励弹窗") == true
        }
        if (closeBtn != null && closeBtn.second.width() > 10 && closeBtn.second.height() > 10) {
            Human.tapRect(svc, closeBtn.second)
            Human.sleep(600, 900)
        } else {
            svc.back()
            Human.sleep(600, 900)
        }
    }

    /** 支付宝小程序/小游戏常拦截系统返回或退到桌面，优先点击右上角「更多」旁的「关闭」胶囊回到森林。 */
    private suspend fun closeMiniProgramOverlayIfPresent(svc: AutoService, screenW: Int, screenH: Int): Boolean {
        if (svc.activePackage() != AlipayPage.PKG || isDrawerOpen(svc)) return false
        val closeNode = svc.findNode(AlipayPage.PKG) { n ->
            if (!n.isVisibleToUser) return@findNode false
            val desc = n.contentDescription?.toString()?.trim().orEmpty()
            val text = n.text?.toString()?.trim().orEmpty()
            desc == "关闭" || text == "关闭"
        } ?: return false
        val r = closeNode.second
        val inTopRightCapsule = r.centerX() > (screenW * 0.85f).toInt() &&
            r.centerY() < (screenH * 0.14f).toInt() &&
            r.width() in 20..(screenW * 0.18f).toInt() &&
            r.height() in 20..(screenW * 0.18f).toInt()
        if (!inTopRightCapsule) return false

        val hasMoreNeighbor = svc.findNode(AlipayPage.PKG) { n ->
            if (!n.isVisibleToUser) return@findNode false
            val desc = n.contentDescription?.toString()?.trim().orEmpty()
            val text = n.text?.toString()?.trim().orEmpty()
            desc == "更多" || text == "更多"
        }?.second?.let { mr ->
            mr.centerX() in (r.centerX() - screenW / 4) until r.centerX() &&
                abs(mr.centerY() - r.centerY()) < screenW / 24
        } == true
        if (!hasMoreNeighbor) return false

        AppLog.i("日常领奖励: 点击小程序右上角「关闭」退出小游戏 @ ${r.toShortString()}")
        Human.tapRect(svc, r)
        Human.sleep(1100, 1500)
        return true
    }
}
