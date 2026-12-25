package com.antforest.auto.collect

import android.content.Context
import android.graphics.Rect
import com.antforest.auto.AutoService
import com.antforest.auto.alipay.AlipayPage
import com.antforest.auto.alipay.ForestNavigator
import com.antforest.auto.core.AppLog
import com.antforest.auto.core.Human
import com.antforest.auto.data.CountdownStore
import com.antforest.auto.domain.countdown.OwnCountdown
import com.antforest.auto.vision.Vision

/**
 * 森林天空区逐球收取 & 自己森林能量倒计时扫描。
 */
object OwnForestCollector {

    /** 收取当前页面（自己或降级模式下的好友）森林能量球（最多 2 轮确认收净）。 */
    suspend fun collectEnergyBalls(
        svc: AutoService,
        isFriend: Boolean,
        @Suppress("UNUSED_PARAMETER") doubleClick: Boolean
    ): Int {
        val maxRounds = 2
        var totalClicks = 0

        for (round in 1..maxRounds) {
            if (svc.activePackage() != AlipayPage.PKG) break
            val bmp = svc.screenshot() ?: break
            val balls = try {
                Vision.findEnergyBalls(bmp)
            } finally {
                bmp.recycle()
            }

            if (balls.isEmpty()) {
                if (round == 1) AppLog.i("${if (isFriend) "好友" else "自己"}森林: 未检测到可收能量球")
                break
            }

            AppLog.i(
                "${if (isFriend) "好友" else "自己"}森林 第${round}轮: 发现 ${balls.size} 颗球 " +
                    balls.joinToString(", ") { "${it.label}(${it.x.toInt()},${it.y.toInt()})" }
            )

            for (ball in balls) {
                if (svc.activePackage() != AlipayPage.PKG) return totalClicks
                Human.tap(svc, ball.x, ball.y, jitterPx = 10f)
                totalClicks++
                Human.sleep(230, 420)
                if (!isFriend) {
                    val title = ForestNavigator.readPageTitle(svc)
                    if (title.isNotEmpty() && !AlipayPage.isOwnForestTitle(title)) {
                        AppLog.w("自己森林点击 (${ball.x.toInt()},${ball.y.toInt()}) 后误入页面 [title=$title]，执行返回")
                        svc.back()
                        Human.sleep(900, 1200)
                        return totalClicks
                    }
                } else {
                    val title = ForestNavigator.readPageTitle(svc)
                    if (title.isNotEmpty() && !AlipayPage.isFriendForestTitle(title)) {
                        AppLog.w("好友森林点击 (${ball.x.toInt()},${ball.y.toInt()}) 后误入页面 [title=$title]，执行返回")
                        svc.back()
                        Human.sleep(900, 1200)
                        return totalClicks
                    }
                    if (FriendPopupDismissal.dismissIfPresent(svc, forceBackIfNone = false)) {
                        AppLog.w("好友森林点击后触发复活/阻塞弹窗，已关闭并跳过该好友剩余球")
                        return totalClicks
                    }
                }
            }

            if (round < maxRounds) {
                Human.sleep(950L, 1250L)
            }
        }
        return totalClicks
    }

    /** 扫描自己森林天空区的未成熟能量球倒计时（含弹窗遮挡自动返回重试）。 */
    suspend fun scanOwnCountdowns(ctx: Context, svc: AutoService) {
        repeat(2) { attempt ->
            if (svc.activePackage() != AlipayPage.PKG ||
                AlipayPage.isFriendForestTitle(ForestNavigator.readPageTitle(svc))
            ) {
                return
            }
            val bmp = svc.screenshot() ?: return
            val w = bmp.width
            val h = bmp.height
            val capturedAt = System.currentTimeMillis()
            val items = try {
                val sky = Rect(w * 4 / 100, h * 17 / 100, w * 96 / 100, h * 42 / 100)
                Vision.ocr(bmp, sky)
            } finally {
                bmp.recycle()
            }
            val texts = items.map { it.text }
            if (attempt == 0 && OwnCountdown.hasBlockingOverlay(texts)) {
                AppLog.w("自己森林天空区疑似被弹窗/活动页遮挡，返回重试: OCR=${texts.take(6).joinToString(" | ")}")
                svc.back()
                Human.sleep(1000, 1400)
                return@repeat
            }
            val own = OwnCountdown.extractFromSkyOcr(
                items = items.map { it.toTextBox() },
                screenWidth = w,
                screenHeight = h,
                capturedAt = capturedAt
            )
            if (own.isNotEmpty()) {
                CountdownStore.upsertAll(ctx, own)
                val detail = own.sortedBy { it.matureAtMillis }
                    .joinToString(", ") { "${it.rawText}→${it.formatTime()}" }
                AppLog.i("自己森林发现 ${own.size} 个倒计时: $detail")
                CountdownStore.scheduleNextSnipe(ctx)
            } else if (items.isNotEmpty()) {
                AppLog.i("自己森林天空区未发现倒计时，OCR=${texts.take(8).joinToString(" | ")}")
            }
            return
        }
    }
}
