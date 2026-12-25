package com.antforest.auto.game.plugins

import android.content.Context
import com.antforest.auto.AutoService
import com.antforest.auto.alipay.AlipayPage
import com.antforest.auto.core.AppLog
import com.antforest.auto.core.Human
import com.antforest.auto.data.DailyStateStore
import com.antforest.auto.game.GameLabels
import com.antforest.auto.game.GameLoop
import com.antforest.auto.vision.FastCapture
import com.antforest.auto.vision.Vision

/**
 * M3 打地鼠插件：先确认倒计时或首次引导开始按钮，再使用 [GameLoop] 跟踪草垛上方的头像。
 */
object WhackMolePlugin {

    suspend fun run(ctx: Context, svc: AutoService): Boolean {
        if (DailyStateStore.read(ctx).whackMoleDone) {
            AppLog.i("打地鼠: 今日已完成，跳过")
            return false
        }

        if (FastCapture.isReady && !FastCapture.verifyStream()) {
            AppLog.w("打地鼠: 截屏流无有效帧，保留游戏机会")
            return false
        }
        if (!enterFromHome(svc)) {
            AppLog.w("打地鼠: 未找到首页入口 (computedList-whackMoleEntry)，跳过")
            return false
        }
        Human.sleep(1800, 2100)

        val texts = svc.collectTexts(AlipayPage.PKG).joinToString("|")
        if (texts.contains("今日次数已用完") || texts.contains("明日再来") || texts.contains("明天再来")) {
            AppLog.i("打地鼠: 今日次数已用完")
            DailyStateStore.markWhackMole(ctx)
            return false
        }

        val seconds = awaitGame(svc) ?: run {
            AppLog.w("打地鼠: 未确认倒计时或开始按钮，跳过")
            return false
        }
        AppLog.i("打地鼠: 开始识别头像，剩余 ${seconds}s")
        if (!GameLoop.play(ctx, svc, rain = false, seconds = seconds)) return false

        Human.sleep(2200, 3000)
        if (svc.activePackage() != AlipayPage.PKG) return false
        collectRewardModal(svc)
        DailyStateStore.markWhackMole(ctx)
        AppLog.i("打地鼠: 本轮完成并已记录今日完成状态")
        return true
    }

    private suspend fun enterFromHome(svc: AutoService): Boolean {
        val node = svc.findNode(AlipayPage.PKG) { n ->
            val id = n.viewIdResourceName.orEmpty()
            val t = n.text?.toString().orEmpty()
            id.contains("whackMoleEntry") || (t.contains("打地鼠") && n.isClickable)
        }
        if (node != null && node.second.width() > 30 && node.second.top > 800) {
            AppLog.i("打地鼠: 点击原生入口 [${node.first.text}] @ ${node.second.toShortString()}")
            return svc.activePackage() == AlipayPage.PKG && Human.tapRect(svc, node.second)
        }
        return false
    }

    private suspend fun awaitGame(svc: AutoService): Int? {
        repeat(4) {
            if (svc.activePackage() != AlipayPage.PKG) return null
            GameLabels.moleSeconds(svc.collectTexts(AlipayPage.PKG))?.let { return it }
            val node = svc.findNode(AlipayPage.PKG) { n ->
                n.isVisibleToUser && (
                    GameLabels.moleStart(n.text?.toString().orEmpty()) ||
                        GameLabels.moleStart(n.contentDescription?.toString().orEmpty())
                    )
            }
            if (node != null && node.second.width() > 40 && node.second.height() > 10) {
                if (Human.tapRect(svc, node.second)) return 6
            }
            val bmp = svc.screenshot() ?: return null
            val items = try {
                Vision.ocr(bmp)
            } finally {
                bmp.recycle()
            }
            if (svc.activePackage() != AlipayPage.PKG) return null
            GameLabels.moleSeconds(items.map { item -> item.text })?.let { return it }
            val hit = items.firstOrNull { item -> GameLabels.moleStart(item.text) }
            if (hit != null && Human.tapRect(svc, hit.bounds)) return 6
        }
        return null
    }

    private suspend fun collectRewardModal(svc: AutoService) {
        val kws = setOf("开心收下", "收下能量")
        repeat(2) {
            if (svc.activePackage() != AlipayPage.PKG) return
            val btn = svc.findNode(AlipayPage.PKG) { n ->
                n.text?.toString()?.trim().orEmpty() in kws
            }
            if (btn != null && btn.second.width() > 20) {
                AppLog.i("打地鼠: 点击结算按钮 [${btn.first.text}]")
                Human.tapRect(svc, btn.second)
                Human.sleep(800, 1200)
            }
        }
    }
}
