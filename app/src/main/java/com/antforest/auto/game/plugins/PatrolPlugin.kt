package com.antforest.auto.game.plugins

import android.content.Context
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.antforest.auto.AutoService
import com.antforest.auto.alipay.AlipayPage
import com.antforest.auto.core.AppLog
import com.antforest.auto.core.Human
import com.antforest.auto.data.DailyStateStore
import com.antforest.auto.game.GameLabels
import com.antforest.auto.game.PatrolDecisionEngine
import com.antforest.auto.game.PatrolDecisionEngine.PatrolButton
import com.antforest.auto.game.PatrolDecisionEngine.PatrolDialogDecision
import com.antforest.auto.game.PatrolProgress
import com.antforest.auto.vision.Vision

/**
 * M3 保护地巡护插件：
 * 从首页进入保护地，循环掷骰子（「Go!」按钮）并通过 [PatrolDecisionEngine] 安全处理事件弹窗、道具与步数耗尽判断。
 */
object PatrolPlugin {

    private data class DialogButton(val label: String, val bounds: Rect)
    private data class DialogSnapshot(val texts: List<String>, val buttons: List<DialogButton>)

    private val fallbackPopupKws = setOf(
        "暂存道具", "放弃道具", "跳过", "开心收下", "收下拼图",
        "领取奖励", "立即领取", "我知道了", "继续前进", "收下", "好的"
    )
    private val ocrOverlayKws = listOf(
        "暂存道具", "放弃道具", "跳过", "追寻踪迹", "暂不设置", "开心收下", "我知道了"
    )

    suspend fun run(ctx: Context, svc: AutoService): Boolean {
        if (DailyStateStore.read(ctx).patrolDone) {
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

        for (step in 1..60) {
            if (svc.activePackage() != AlipayPage.PKG) break

            // 1) 优先处理覆盖在地图上的 AlertDialog（底层 GO 节点在弹窗出现时仍会报告 isVisibleToUser=true）
            val dialog = readTopAlertDialog(svc)
            if (dialog != null) {
                val decision = PatrolDecisionEngine.decideDialog(
                    dialog.texts,
                    dialog.buttons.mapIndexed { idx, b -> PatrolButton(b.label, idx) }
                )
                when (decision) {
                    is PatrolDialogDecision.Exhausted -> {
                        decision.closeButtonIndex?.let { idx ->
                            Human.tapRect(svc, dialog.buttons[idx].bounds)
                            Human.sleep(700, 1100)
                        }
                        AppLog.i("保护地巡护: 步数已用完 (弹窗确认, 共掷 $rolls 次)")
                        DailyStateStore.markPatrol(ctx)
                        break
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
                        Human.sleep(3200, 4000)
                        continue
                    }
                    is PatrolDialogDecision.ClickAction -> {
                        unknownDialogStreak = 0
                        val btn = dialog.buttons[decision.buttonIndex]
                        AppLog.i("保护地巡护: 处理弹窗 [${decision.reason}]")
                        Human.tapRect(svc, btn.bounds)
                        if (decision.reason == "追寻踪迹" || decision.reason == "跳过") {
                            Human.sleep(2200, 3000)
                        } else {
                            Human.sleep(1300, 1900)
                        }
                        continue
                    }
                    null -> {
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
                if (go == null || GameLabels.steps(badgeItems.map { it.text }) == null) {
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
            val stepsLeft = GameLabels.steps(items.map { it.text })
            if (stepsLeft == null) {
                AppLog.i("保护地巡护: 剩余步数=? Go按钮=${target != null} ocr=${items.map { it.text }}")
            } else {
                AppLog.i("保护地巡护: 剩余步数=$stepsLeft Go按钮=${target != null}")
            }
            if (target == null || svc.activePackage() != AlipayPage.PKG) break
            if (stepsLeft == 0) {
                AppLog.i("保护地巡护: 步数已用完 (共掷 $rolls 次)")
                DailyStateStore.markPatrol(ctx)
                break
            }
            if (!progress.canRoll(stepsLeft)) {
                AppLog.w("保护地巡护: 连续三次未确认步数减少，停止并保留重试机会")
                break
            }
            if (!Human.tapRect(svc, target)) break
            rolls++
            Human.sleep(3200, 4000)
        }
        return rolls > 0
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
            val hit = Vision.findOcr(Vision.ocr(bmp, roi), "保护地")
            if (hit != null) {
                AppLog.i("保护地巡护: OCR 点击「保护地」@ ${hit.bounds.toShortString()}")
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
