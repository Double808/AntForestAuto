package com.antforest.auto.game.plugins

import android.content.Context
import android.graphics.Rect
import com.antforest.auto.AutoService
import com.antforest.auto.alipay.AlipayPage
import com.antforest.auto.core.AppLog
import com.antforest.auto.core.Human
import com.antforest.auto.data.Config
import com.antforest.auto.data.DailyStateStore
import com.antforest.auto.game.GameLabels
import com.antforest.auto.game.GameLoop
import com.antforest.auto.vision.FastCapture
import com.antforest.auto.vision.OcrItem
import com.antforest.auto.vision.Vision
import kotlin.math.abs

/**
 * M3 能量雨插件（每日 2 次 + 自动赠送预设好友获取第 2 次机会）：
 * - 入口：蚂蚁森林首页「森林广场」原生按钮 `computedList-energyRainEntry`（或 OCR "能量雨"）
 * - 多目标追踪并预测下落位置，只有检测到游戏画面才点击
 * - 第 2 次机会：第 1 轮结算后自动点击「送好友机会 / 邀请好友」→ 赠送给预设互助好友 → 自动打完第 2 轮
 */
object EnergyRainPlugin {

    suspend fun run(ctx: Context, svc: AutoService): Int {
        val today = DailyStateStore.read(ctx)
        if (today.energyRainRounds >= 2) {
            AppLog.i("能量雨: 今日已完成 2 轮，跳过")
            return 0
        }

        if (!enterFromHome(svc)) {
            AppLog.w("能量雨: 未找到入口，跳过")
            return 0
        }
        Human.sleep(2200, 2800)

        var roundsDone = today.energyRainRounds
        var invited = false

        while (roundsDone < 2 && svc.activePackage() == AlipayPage.PKG) {
            val texts = svc.collectTexts(AlipayPage.PKG)
            val allStr = texts.joinToString("|")
            if (allStr.contains("今日机会已用完") || allStr.contains("明天再来")) {
                AppLog.i("能量雨: 今日机会已用完")
                DailyStateStore.markEnergyRain(ctx, 2)
                break
            }

            if (FastCapture.isReady && !FastCapture.verifyStream()) {
                AppLog.w("能量雨: 截屏流无有效帧，保留游戏机会")
                break
            }

            var started = tapStartButton(svc)
            if (!started && !invited) {
                Human.sleep(1300, 1600)
                started = tapStartButton(svc)
            }
            if (!started && !invited) {
                invited = tryInviteFriendForSecondChance(ctx, svc)
                if (invited) {
                    Human.sleep(1800, 2400)
                    started = tapStartButton(svc)
                }
            }
            if (!started && invited && svc.activePackage() == AlipayPage.PKG &&
                svc.collectTexts(AlipayPage.PKG).any { it == "送TA机会" || it == "选择好友" }
            ) {
                svc.back()
                Human.sleep(1500, 2000)
                started = tapStartButton(svc)
            }
            if (!started) {
                AppLog.w("能量雨: 未找到开始按钮，结束")
                break
            }

            AppLog.i("能量雨: 第 ${roundsDone + 1} 轮开始！")
            if (!GameLoop.play(ctx, svc, rain = true, seconds = 15)) break
            roundsDone++
            DailyStateStore.markEnergyRain(ctx, roundsDone)
            AppLog.i("能量雨: 第 $roundsDone 轮结束，等待结算...")
            Human.sleep(2600, 3400)

            if (roundsDone == 2 && svc.activePackage() == AlipayPage.PKG) dismissSettlement(svc)
        }

        return roundsDone - today.energyRainRounds
    }

    private suspend fun enterFromHome(svc: AutoService): Boolean {
        val node = svc.findNode(AlipayPage.PKG) { n ->
            val id = n.viewIdResourceName.orEmpty()
            val t = n.text?.toString().orEmpty()
            id.contains("energyRainEntry") || (t.contains("能量雨") && n.isClickable)
        }
        if (node != null && node.second.width() > 30 && node.second.top > 800) {
            AppLog.i("能量雨: 点击原生入口 [${node.first.text}] @ ${node.second.toShortString()}")
            return svc.activePackage() == AlipayPage.PKG && Human.tapRect(svc, node.second)
        }

        val bmp = svc.screenshot() ?: return false
        return try {
            val h = bmp.height
            val roi = Rect(0, (h * 0.55f).toInt(), bmp.width, (h * 0.96f).toInt())
            val hit = Vision.findOcrExact(bmp, roi, "能量雨")
            if (hit != null) {
                AppLog.i("能量雨: OCR 点击入口 (${hit.text}) @ ${hit.bounds.toShortString()}")
                svc.activePackage() == AlipayPage.PKG && Human.tapRect(svc, hit.bounds)
            } else false
        } finally {
            bmp.recycle()
        }
    }

    private suspend fun tapStartButton(svc: AutoService): Boolean {
        if (svc.activePackage() != AlipayPage.PKG) return false
        val node = svc.findNode(AlipayPage.PKG) { n ->
            GameLabels.rainStart(n.text?.toString().orEmpty())
        }
        if (node != null && node.second.width() > 40) {
            AppLog.i("能量雨: 点击开始 [${node.first.text}]")
            return svc.activePackage() == AlipayPage.PKG && Human.tapRect(svc, node.second)
        }

        val bmp = svc.screenshot() ?: return false
        return try {
            val hit = Vision.ocr(bmp).firstOrNull { GameLabels.rainStart(it.text) }
            if (hit != null) {
                AppLog.i("能量雨: OCR 点击开始 [${hit.text}]")
                svc.activePackage() == AlipayPage.PKG && Human.tapRect(svc, hit.bounds)
            } else false
        } finally {
            bmp.recycle()
        }
    }

    private suspend fun tryInviteFriendForSecondChance(ctx: Context, svc: AutoService): Boolean {
        if (svc.activePackage() != AlipayPage.PKG) return false
        val inviteNode = svc.findNode(AlipayPage.PKG) { n ->
            GameLabels.rainInvite(n.text?.toString().orEmpty())
        }
        val clickedInvite = if (inviteNode != null && inviteNode.second.width() > 30) {
            AppLog.i("能量雨: 点击邀请/赠送按钮 [${inviteNode.first.text}]")
            svc.activePackage() == AlipayPage.PKG && Human.tapRect(svc, inviteNode.second)
        } else {
            val bmp = svc.screenshot()
            if (bmp != null) {
                try {
                    val hit = Vision.ocr(bmp).firstOrNull { GameLabels.rainInvite(it.text) }
                    if (hit != null) {
                        AppLog.i("能量雨: OCR 点击邀请/赠送 [${hit.text}]")
                        svc.activePackage() == AlipayPage.PKG && Human.tapRect(svc, hit.bounds)
                    } else false
                } finally {
                    bmp.recycle()
                }
            } else false
        }

        if (!clickedInvite) return false
        Human.sleep(1600, 2200)

        val targetFriend = Config.energyRainFriend(ctx)
        val bmp = svc.screenshot() ?: return false
        val sent = try {
            val items = Vision.ocr(bmp)
            if (targetFriend.isNotEmpty()) {
                val friendItem = items.singleOrNull { it.text.trim() == targetFriend.trim() }
                if (friendItem != null) {
                    val cy = friendItem.bounds.exactCenterY()
                    val sendBtn = items.singleOrNull {
                        abs(it.bounds.exactCenterY() - cy) < 70f &&
                            it.bounds.left > friendItem.bounds.right &&
                            GameLabels.sendButton(it.text)
                    }
                    if (sendBtn != null) {
                        AppLog.i("能量雨: 赠送机会给指定好友 [$targetFriend]")
                        svc.activePackage() == AlipayPage.PKG && Human.tapRect(svc, sendBtn.bounds)
                    } else false
                } else {
                    AppLog.w("能量雨: 无法唯一匹配指定好友，跳过赠送")
                    false
                }
            } else {
                tapFirstSendButton(svc, items)
            }
        } finally {
            bmp.recycle()
        }

        if (!sent) return false
        Human.sleep(1500, 2200)

        val confirm = svc.findNode(AlipayPage.PKG) { n ->
            val t = n.text?.toString()?.trim().orEmpty()
            t == "确定" || t == "确认赠送"
        }
        if (svc.activePackage() != AlipayPage.PKG) return false
        if (confirm != null && confirm.second.width() > 20) {
            Human.tapRect(svc, confirm.second)
            Human.sleep(1200, 1600)
        }
        return true
    }

    private suspend fun tapFirstSendButton(svc: AutoService, items: List<OcrItem>): Boolean {
        val btn = items.firstOrNull {
            GameLabels.sendButton(it.text) && it.bounds.left > 500
        } ?: return false
        AppLog.i("能量雨: 点击 [${btn.text}] @ ${btn.bounds.toShortString()}")
        return svc.activePackage() == AlipayPage.PKG && Human.tapRect(svc, btn.bounds)
    }

    private suspend fun dismissSettlement(svc: AutoService) {
        val close = svc.findNode(AlipayPage.PKG) { n ->
            val t = n.text?.toString().orEmpty()
            t.contains("我知道了") || t.contains("开心收下") || t.contains("返回森林")
        }
        if (close != null && close.second.width() > 20) {
            Human.tapRect(svc, close.second)
            Human.sleep(600, 900)
        }
    }
}
