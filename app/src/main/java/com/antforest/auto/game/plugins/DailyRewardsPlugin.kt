package com.antforest.auto.game.plugins

import android.content.Context
import android.graphics.Rect
import com.antforest.auto.AutoService
import com.antforest.auto.alipay.AlipayPage
import com.antforest.auto.core.AppLog
import com.antforest.auto.core.Human
import com.antforest.auto.data.DailyStateStore
import com.antforest.auto.vision.Vision

/**
 * M3 日常领奖励插件：点击蚂蚁森林首页「领奖励」，自动领取面板内所有可领取的签到与活力值奖励。
 */
object DailyRewardsPlugin {

    private val claimKeywords = listOf("领取", "签到", "立即领取", "去领取", "开心收下")

    fun isClaimableButtonLabel(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || trimmed.contains("已领取") || trimmed.contains("已签到")) return false
        return claimKeywords.any { trimmed == it || (trimmed.length <= 5 && trimmed.contains(it)) }
    }

    suspend fun run(ctx: Context, svc: AutoService): Int {
        if (DailyStateStore.read(ctx).rewardsDone) {
            AppLog.i("日常领奖励: 今日已完成，跳过")
            return 0
        }

        val bmp = svc.screenshot() ?: return 0
        val clickedEntry = try {
            val w = bmp.width
            val h = bmp.height
            val roi = Rect((w * 0.25f).toInt(), (h * 0.58f).toInt(), (w * 0.58f).toInt(), (h * 0.72f).toInt())
            val hit = Vision.findOcr(Vision.ocr(bmp, roi), "领奖励")
            if (hit != null) {
                AppLog.i("日常领奖励: OCR 点击「领奖励」@ ${hit.bounds.toShortString()}")
                Human.tapRect(svc, hit.bounds)
                true
            } else {
                val pt = Vision.pt(w, h, 0.41f, 0.65f)
                AppLog.i("日常领奖励: 比例兜底点击「领奖励」(${pt.x.toInt()},${pt.y.toInt()})")
                Human.tap(svc, pt.x, pt.y)
                true
            }
        } finally {
            bmp.recycle()
        }
        if (!clickedEntry) return 0
        Human.sleep(1600, 2200)

        var claimed = 0
        for (round in 1..6) {
            val btn = svc.findNode(AlipayPage.PKG) { n ->
                isClaimableButtonLabel(n.text?.toString().orEmpty()) && n.isClickable
            }
            if (btn != null && btn.second.width() > 20 && btn.second.top > 300) {
                AppLog.i("日常领奖励: 点击 [${btn.first.text}]")
                Human.tapRect(svc, btn.second)
                claimed++
                Human.sleep(900, 1400)
            } else {
                break
            }
        }

        DailyStateStore.markRewards(ctx)
        AppLog.i("日常领奖励: 共领取 $claimed 项")
        return claimed
    }
}
