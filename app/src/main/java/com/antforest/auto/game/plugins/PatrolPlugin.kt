package com.antforest.auto.game.plugins

import android.content.Context
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.antforest.auto.AutoService
import com.antforest.auto.ai.AiVisionAssistant
import com.antforest.auto.ai.AiVisionPolicy
import com.antforest.auto.alipay.AlipayPage
import com.antforest.auto.alipay.ForestNavigator
import com.antforest.auto.core.AppLog
import com.antforest.auto.core.Human
import com.antforest.auto.data.DailyStateStore
import com.antforest.auto.game.GameLabels
import com.antforest.auto.game.PatrolDecisionEngine
import com.antforest.auto.game.PatrolDecisionEngine.PatrolButton
import com.antforest.auto.game.PatrolDecisionEngine.PatrolDialogDecision
import com.antforest.auto.game.PatrolProgress
import com.antforest.auto.vision.Vision
import kotlinx.coroutines.delay

/**
 * M3 保护地巡护插件：
 * 从首页进入保护地，循环掷骰子（「Go!」按钮）并通过 [PatrolDecisionEngine] 安全处理事件弹窗、道具与步数耗尽判断。
 */
object PatrolPlugin {

    private data class DialogButton(val label: String, val bounds: Rect)
    private data class DialogSnapshot(val texts: List<String>, val buttons: List<DialogButton>)

    private const val MIUI_SECURITY_PKG = "com.miui.securitycenter"
    private const val MAX_MORE_STEPS_JUMPS = 4
    private const val MAX_STEP_REDEEM_ATTEMPTS = 2
    private val miuiAllowLabels = setOf("允许", "始终允许", "打开", "继续打开", "确认")
    private val fallbackPopupKws = setOf(
        "暂存道具", "放弃道具", "跳过", "开心收下", "收下拼图",
        "领取奖励", "立即领取", "我知道了", "继续前进", "收下", "好的"
    )
    private val ocrOverlayKws = listOf(
        "暂存道具", "放弃道具", "跳过", "追寻踪迹", "暂不设置", "开心收下", "我知道了"
    )

    suspend fun run(ctx: Context, svc: AutoService, force: Boolean = false): Boolean {
        if (!force && DailyStateStore.read(ctx).patrolDone) {
            AppLog.i("保护地巡护: 今日已完成，跳过")
            return false
        }
        if (!enterPatrolFromHome(svc)) {
            AppLog.w("保护地巡护: 未找到首页入口，跳过")
            return false
        }
        waitPatrolReady(svc)

        val progress = PatrolProgress()
        var rolls = 0
        var unknownDialogStreak = 0
        var moreStepsJumps = 0
        var stepRedeemAttempts = 0
        var claimedExtraSteps = 0
        var moreStepsExhausted = false
        val triedMoreStepsKeys = HashSet<String>()

        for (step in 1..90) {
            if (svc.activePackage() != AlipayPage.PKG) break

            // 1) 优先处理覆盖在地图上的 AlertDialog（底层 GO 节点在弹窗出现时仍会报告 isVisibleToUser=true）
            val dialog = readTopAlertDialog(svc)
            if (dialog != null) {
                val isMoreSteps = PatrolDecisionEngine.isMoreStepsDialog(dialog.texts)
                val skipIndices = if (isMoreSteps) {
                    dialog.buttons.mapIndexedNotNull { idx, b ->
                        val rowKey = "row@${b.bounds.top / 70}"
                        val exactKey = "${b.label.trim()}@${b.bounds.top / 60}"
                        if (rowKey in triedMoreStepsKeys || exactKey in triedMoreStepsKeys) idx else null
                    }.toSet()
                } else emptySet()

                val decision = PatrolDecisionEngine.decideDialog(
                    texts = dialog.texts,
                    buttons = dialog.buttons.mapIndexed { idx, b -> PatrolButton(b.label, idx) },
                    allowMoreStepsJump = moreStepsJumps < MAX_MORE_STEPS_JUMPS,
                    allowStepRedeem = stepRedeemAttempts < MAX_STEP_REDEEM_ATTEMPTS,
                    skipButtonIndices = skipIndices
                )
                when (decision) {
                    is PatrolDialogDecision.Exhausted -> {
                        decision.closeButtonIndex?.let { idx ->
                            Human.tapRect(svc, dialog.buttons[idx].bounds)
                            Human.sleep(700, 1100)
                        }
                        if (claimedExtraSteps > 0) {
                            AppLog.i("保护地巡护: 关闭弹窗，继续消耗已领取/兑换的 $claimedExtraSteps 次新步数")
                            claimedExtraSteps = 0
                            progress.reset()
                            continue
                        }
                        if (!isMoreSteps && !moreStepsExhausted) {
                            AppLog.i("保护地巡护: 弹窗提示步数归零，打开「更多步数」检查步数兑换与额外任务")
                            if (openMoreStepsDialog(svc)) {
                                continue
                            }
                            moreStepsExhausted = true
                        }
                        moreStepsExhausted = true
                        AppLog.i("保护地巡护: 步数已用完 (弹窗确认, 共掷 $rolls 次, 步数兑换尝试 $stepRedeemAttempts 次, 跳转领步数 $moreStepsJumps 次)")
                        DailyStateStore.markPatrol(ctx)
                        break
                    }
                    is PatrolDialogDecision.JumpForMoreSteps -> {
                        unknownDialogStreak = 0
                        moreStepsJumps++
                        val btn = dialog.buttons[decision.buttonIndex]
                        triedMoreStepsKeys += "row@${btn.bounds.top / 70}"
                        AppLog.i("保护地巡护: 更多步数跳转任务 [${decision.label}] (第 $moreStepsJumps/$MAX_MORE_STEPS_JUMPS 次)")
                        val returned = executeMoreStepsJump(ctx, svc, btn.bounds)
                        if (!returned) {
                            AppLog.w("保护地巡护: 跳转领步数后未能回到保护地，终止本轮")
                            break
                        }
                        continue
                    }
                    is PatrolDialogDecision.ContinuePatrol -> {
                        unknownDialogStreak = 0
                        val btn = dialog.buttons[decision.buttonIndex]
                        AppLog.i("保护地巡护: 弹窗点击 [${btn.label}] 剩余步数=${decision.stepsLeft ?: "?"}")
                        if (!progress.canRoll(decision.stepsLeft)) {
                            AppLog.w("保护地巡护: 连续三次未确认步数减少，停止并保留重试机会")
                            break
                        }
                        if (!Human.tapRect(svc, btn.bounds)) break
                        rolls++
                        waitAfterRoll(svc)
                        continue
                    }
                    is PatrolDialogDecision.ClickAction -> {
                        unknownDialogStreak = 0
                        val btn = dialog.buttons[decision.buttonIndex]
                        val btnKey = "${btn.label.trim()}@${btn.bounds.top / 60}"
                        if (decision.reason.startsWith("领取步数:")) {
                            claimedExtraSteps++
                            progress.reset()
                        } else if (decision.reason.startsWith("兑换步数:")) {
                            stepRedeemAttempts++
                            triedMoreStepsKeys += btnKey
                            AppLog.i("保护地巡护: 尝试步数兑换 [${decision.reason}] (第 $stepRedeemAttempts/$MAX_STEP_REDEEM_ATTEMPTS 次)")
                            if (!Human.tapRect(svc, btn.bounds)) break
                            Human.sleep(1800, 2400)
                            if (svc.activePackage() == AlipayPage.PKG &&
                                readTopAlertDialog(svc) == null && findGoButton(svc) == null
                            ) {
                                // 若「去兑换」跳到了运动/步数同步二级页，停留片刻后返回保护地
                                AppLog.i("保护地巡护: 步数兑换进入二级页，等待后返回保护地")
                                Human.sleep(2200, 2800)
                                repeat(2) {
                                    if (readTopAlertDialog(svc) != null || findGoButton(svc) != null) return@repeat
                                    svc.back()
                                    Human.sleep(1100, 1500)
                                }
                            }
                            claimedExtraSteps++
                            progress.reset()
                            continue
                        }
                        AppLog.i("保护地巡护: 处理弹窗 [${decision.reason}]")
                        Human.tapRect(svc, btn.bounds)
                        if (decision.reason == "追寻踪迹" || decision.reason == "跳过") {
                            Human.sleep(2200, 3000)
                        } else if (decision.reason == "继续巡护") {
                            Human.sleep(1800, 2500)
                        } else {
                            Human.sleep(1300, 1900)
                        }
                        continue
                    }
                    null -> {
                        val aiDecision = if (dialog.buttons.isNotEmpty()) {
                            AiVisionAssistant.decidePatrolDialog(
                                ctx = ctx,
                                svc = svc,
                                dialogTexts = dialog.texts,
                                buttons = dialog.buttons.map { it.label to it.bounds }
                            )
                        } else null
                        when (aiDecision) {
                            is AiVisionPolicy.ActionDecision.Tap -> {
                                unknownDialogStreak = 0
                                val targetBtn = dialog.buttons.getOrNull(aiDecision.id - 1)
                                if (targetBtn != null) {
                                    AppLog.i("保护地巡护: AI 决策点击弹窗 [${targetBtn.label}] (${aiDecision.reason})")
                                    Human.tapRect(svc, targetBtn.bounds)
                                    Human.sleep(1500, 2100)
                                    continue
                                }
                            }
                            is AiVisionPolicy.ActionDecision.Back -> {
                                unknownDialogStreak = 0
                                AppLog.i("保护地巡护: AI 决策按返回关闭弹窗 (${aiDecision.reason})")
                                svc.back()
                                Human.sleep(1100, 1500)
                                continue
                            }
                            is AiVisionPolicy.ActionDecision.Done -> {
                                AppLog.i("保护地巡护: AI 确认步数已用完 (${aiDecision.reason})")
                                DailyStateStore.markPatrol(ctx)
                                break
                            }
                            else -> Unit
                        }
                        unknownDialogStreak++
                        AppLog.w(
                            "保护地巡护: 未识别 AlertDialog ($unknownDialogStreak/3) " +
                                "texts=${dialog.texts.take(5)} btns=${dialog.buttons.map { it.label }}"
                        )
                        if (unknownDialogStreak >= 3) break
                        Human.sleep(1500, 2200)
                        continue
                    }
                }
            }
            unknownDialogStreak = 0

            // 2) 兼容非 AlertDialog 形式的旧版弹窗
            val texts = svc.collectTexts(AlipayPage.PKG)
            if (texts.any { it.contains("今日巡护次数已用完") || it.contains("已无巡护机会") }) {
                AppLog.i("保护地巡护: 页面提示次数已用完 (共掷 $rolls 次)")
                DailyStateStore.markPatrol(ctx)
                break
            }
            val popup = svc.findNode(AlipayPage.PKG) { n ->
                val t = n.text?.toString()?.trim().orEmpty()
                t in fallbackPopupKws && n.isVisibleToUser
            }
            if (popup != null && popup.second.width() > 30) {
                AppLog.i("保护地巡护: 关闭弹窗 [${popup.first.text}]")
                Human.tapRect(svc, popup.second)
                Human.sleep(1200, 1700)
                continue
            }

            // 3) 地图主界面：读取 GO 按钮与右上角剩余步数角标
            val go = findGoButton(svc)
            val bmp = svc.screenshot() ?: break
            var overlayAction: Pair<String, Rect>? = null
            val items = try {
                val w = bmp.width
                val h = bmp.height
                val roi = if (go != null) {
                    Rect(go.centerX(), go.top - go.height() / 3, go.right + go.width() / 8, go.top + go.height() / 3)
                } else {
                    Rect(w / 4, h * 70 / 100, w * 78 / 100, h * 84 / 100)
                }
                val badgeItems = Vision.ocr(bmp, roi)
                val parsedBadge = if (go != null) {
                    GameLabels.badgeSteps(badgeItems.map { it.text })
                } else {
                    GameLabels.steps(badgeItems.map { it.text })
                }
                if (go == null || parsedBadge == null) {
                    val lower = Vision.ocr(bmp, Rect(0, h * 50 / 100, w, h * 92 / 100))
                    for (kw in ocrOverlayKws) {
                        val hit = lower.firstOrNull { it.text.trim() == kw }
                        if (hit != null) {
                            overlayAction = kw to hit.bounds
                            break
                        }
                    }
                }
                badgeItems
            } finally {
                bmp.recycle()
            }
            if (overlayAction != null) {
                AppLog.i("保护地巡护: OCR 遮罩处理 [${overlayAction.first}]")
                Human.tapRect(svc, overlayAction.second)
                Human.sleep(1600, 2400)
                continue
            }
            val target = go ?: items.firstOrNull {
                it.text.trimEnd('!', '！').equals("Go", ignoreCase = true)
            }?.bounds
            val parsedSteps = if (go != null) {
                GameLabels.badgeSteps(items.map { it.text })
            } else {
                GameLabels.steps(items.map { it.text })
            }
            val stepsLeft = parsedSteps ?: if (go != null) {
                AiVisionAssistant.readPatrolStepsBadge(ctx, svc, go)
            } else null
            if (stepsLeft == null) {
                AppLog.i("保护地巡护: 剩余步数=? Go按钮=${target != null} ocr=${items.map { it.text }}")
            } else {
                AppLog.i("保护地巡护: 剩余步数=$stepsLeft Go按钮=${target != null}")
            }
            if (target == null || svc.activePackage() != AlipayPage.PKG) break
            if (stepsLeft == 0) {
                if (!moreStepsExhausted) {
                    AppLog.i("保护地巡护: 剩余步数为 0，打开「更多步数」检查步数兑换与可领任务")
                    if (openMoreStepsDialog(svc, fallbackGo = target)) {
                        continue
                    }
                    moreStepsExhausted = true
                }
                AppLog.i("保护地巡护: 步数已用完 (共掷 $rolls 次, 步数兑换尝试 $stepRedeemAttempts 次, 跳转领步数 $moreStepsJumps 次)")
                DailyStateStore.markPatrol(ctx)
                break
            }
            if (!progress.canRoll(stepsLeft)) {
                AppLog.w("保护地巡护: 连续三次未确认步数减少，停止并保留重试机会")
                break
            }
            if (!Human.tapRect(svc, target)) break
            rolls++
            waitAfterRoll(svc)
        }

        // 离开保护地子页面回到森林首页，避免后续直接发 Scheme 时支付宝被弹回主首页
        if (svc.activePackage() == AlipayPage.PKG && (findGoButton(svc) != null || findMoreStepsButton(svc) != null)) {
            svc.back()
            Human.sleep(800, 1100)
        }
        return rolls > 0
    }

    /** 掷骰子后等待行走动画完成：先等基础动画，再轮询事件弹窗出现，避免动画中途重复点 GO。 */
    private suspend fun waitAfterRoll(svc: AutoService) {
        Human.sleep(2200, 2600)
        val deadline = System.currentTimeMillis() + 2600L
        while (System.currentTimeMillis() < deadline) {
            if (svc.activePackage() != AlipayPage.PKG) return
            if (readTopAlertDialog(svc) != null) {
                Human.sleep(350, 550)
                return
            }
            delay(450)
        }
    }

    /** 点击保护地右下角「更多步数」按钮（兜底点 GO）弹出「更多巡护步数」任务窗。 */
    private suspend fun openMoreStepsDialog(svc: AutoService, fallbackGo: Rect? = null): Boolean {
        val btn = findMoreStepsButton(svc) ?: fallbackGo ?: findGoButton(svc) ?: return false
        if (!Human.tapRect(svc, btn)) return false
        val deadline = System.currentTimeMillis() + 3500L
        while (System.currentTimeMillis() < deadline) {
            delay(450)
            if (readTopAlertDialog(svc) != null) return true
        }
        return readTopAlertDialog(svc) != null
    }

    /** 执行「更多巡护步数」弹窗内的跳转任务：点击 → 放行淘宝/闲鱼外跳 → 停留 18s → 返回保护地。 */
    private suspend fun executeMoreStepsJump(ctx: Context, svc: AutoService, btnRect: Rect): Boolean {
        val dm = ctx.resources.displayMetrics
        val screenW = dm.widthPixels
        val screenH = dm.heightPixels

        if (!Human.tapRect(svc, btnRect)) return false
        Human.sleep(2000, 2600)

        // 若触发 MIUI 外跳确认框（如跳淘宝/闲鱼），点击「允许」放行
        if (svc.activePackage() == MIUI_SECURITY_PKG) {
            val allowBtn = svc.findNode(MIUI_SECURITY_PKG) { n ->
                val t = n.text?.toString()?.trim().orEmpty()
                t in miuiAllowLabels && n.isVisibleToUser
            }
            if (allowBtn != null && allowBtn.second.width() > 20 && allowBtn.second.height() > 15) {
                AppLog.i("保护地巡护: 允许外跳至目标应用领步数")
                Human.tapRect(svc, allowBtn.second)
                Human.sleep(2200, 2800)
            } else {
                AppLog.w("保护地巡护: 未找到外跳允许按钮，按返回取消")
                svc.back()
                Human.sleep(900, 1200)
                return true
            }
        }

        // 在目标页（支付宝内科普视频/浏览页，或淘宝/闲鱼等外部 App）停留 18 秒并轻滑保持活跃
        val dwellEnd = System.currentTimeMillis() + 18_000L
        var swipes = 0
        AppLog.i("保护地巡护: 跳转任务页停留 18s (当前包=${svc.activePackage()})")
        while (System.currentTimeMillis() < dwellEnd) {
            val remain = dwellEnd - System.currentTimeMillis()
            if (swipes < 2 && remain > 4000L) {
                Human.swipe(svc, screenW * 0.5f, screenH * 0.72f, screenW * 0.5f, screenH * 0.42f, 260, 380)
                swipes++
            }
            delay(minOf(3500L, remain.coerceAtLeast(300L)))
        }

        // 停留结束：若已跳出支付宝，通过森林 Scheme 切回支付宝再进保护地；若仍在支付宝内，按返回找回保护地
        if (svc.activePackage() != AlipayPage.PKG) {
            AppLog.i("保护地巡护: 外跳停留结束，切回蚂蚁森林并重新进入保护地")
            if (!ForestNavigator.openOwnForest(ctx, svc).entered) return false
            if (!enterPatrolFromHome(svc)) return false
            waitPatrolReady(svc)
            return true
        }

        repeat(3) {
            if (readTopAlertDialog(svc) != null || findGoButton(svc) != null) return true
            svc.back()
            Human.sleep(1100, 1500)
            if (readTopAlertDialog(svc) != null || findGoButton(svc) != null) return true
        }
        // 兜底：若回退过头到了森林首页，重新进入保护地
        if (AlipayPage.isOwnForestTitle(ForestNavigator.readPageTitle(svc))) {
            if (!enterPatrolFromHome(svc)) return false
            waitPatrolReady(svc)
            return true
        }
        return readTopAlertDialog(svc) != null || findGoButton(svc) != null
    }

    private suspend fun waitPatrolReady(svc: AutoService) {
        val deadline = System.currentTimeMillis() + 8500L
        Human.sleep(1800, 2300)
        while (System.currentTimeMillis() < deadline) {
            if (svc.activePackage() != AlipayPage.PKG) return
            if (readTopAlertDialog(svc) != null || findGoButton(svc) != null) {
                Human.sleep(400, 700)
                return
            }
            Human.sleep(500, 700)
        }
    }

    private fun findGoButton(svc: AutoService): Rect? =
        svc.findNode(AlipayPage.PKG) {
            it.isVisibleToUser && it.isClickable && it.contentDescription?.toString() == "GO"
        }?.second?.takeIf { it.width() > 30 && it.height() > 20 }

    private fun findMoreStepsButton(svc: AutoService): Rect? =
        svc.findNode(AlipayPage.PKG) {
            it.isVisibleToUser && it.isClickable && it.contentDescription?.toString() == "更多步数"
        }?.second?.takeIf { it.width() > 30 && it.height() > 20 }

    private fun readTopAlertDialog(svc: AutoService): DialogSnapshot? {
        val dialogNode = svc.findAllNodes(AlipayPage.PKG) {
            it.isVisibleToUser && it.className?.toString()?.endsWith("AlertDialog") == true
        }.lastOrNull()?.first ?: return null

        val texts = ArrayList<String>()
        val buttons = ArrayList<DialogButton>()

        fun collect(node: AccessibilityNodeInfo) {
            val t = node.text?.toString()?.trim().orEmpty()
            val d = node.contentDescription?.toString()?.trim().orEmpty()
            if (t.isNotEmpty()) texts += t
            if (d.isNotEmpty() && d != t) texts += d
            if (node.isVisibleToUser && node.isClickable) {
                val r = Rect()
                node.getBoundsInScreen(r)
                val label = t.ifEmpty { d }
                if (label.isNotEmpty() && r.width() > 20 && r.height() > 20) {
                    buttons += DialogButton(label, r)
                }
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { collect(it) }
            }
        }
        collect(dialogNode)
        return DialogSnapshot(texts, buttons)
    }

    private suspend fun enterPatrolFromHome(svc: AutoService): Boolean {
        val node = svc.findNode(AlipayPage.PKG) { n ->
            val t = n.text?.toString().orEmpty()
            t.contains("保护地出现小动物") || t == "保护地"
        }
        if (node != null && node.second.width() > 30 && node.second.top in 200..2200) {
            AppLog.i("保护地巡护: 点击节点 [${node.first.text}]")
            Human.tapRect(svc, node.second)
            return true
        }

        val bmp = svc.screenshot() ?: return false
        return try {
            val w = bmp.width
            val h = bmp.height
            val roi = Rect(0, (h * 0.46f).toInt(), (w * 0.42f).toInt(), (h * 0.64f).toInt())
            val hit = Vision.findOcrExact(bmp, roi, "保护地")
            if (hit != null) {
                AppLog.i("保护地巡护: OCR 点击「保护地」(${hit.text}) @ ${hit.bounds.toShortString()}")
                Human.tapRect(svc, hit.bounds)
                true
            } else {
                val pt = Vision.pt(w, h, 0.117f, 0.527f)
                AppLog.i("保护地巡护: 比例兜底点击 (${pt.x.toInt()},${pt.y.toInt()})")
                Human.tap(svc, pt.x, pt.y)
                true
            }
        } finally {
            bmp.recycle()
        }
    }
}
