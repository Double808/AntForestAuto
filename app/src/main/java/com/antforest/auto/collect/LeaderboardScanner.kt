package com.antforest.auto.collect

import android.content.Context
import android.graphics.Rect
import com.antforest.auto.AutoService
import com.antforest.auto.alipay.AlipayPage
import com.antforest.auto.core.AppLog
import com.antforest.auto.core.Human
import com.antforest.auto.data.CountdownEntry
import com.antforest.auto.data.CountdownStore
import com.antforest.auto.domain.countdown.FriendCountdownParser
import com.antforest.auto.vision.Vision

/**
 * 自己森林下方「好友排行榜」翻页倒计时扫描器。
 */
object LeaderboardScanner {

    suspend fun scanFriendCountdowns(
        ctx: Context,
        svc: AutoService,
        maxScrolls: Int = 7
    ): Int {
        val dm = ctx.resources.displayMetrics
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()
        val found = ArrayList<CountdownEntry>()
        val now = System.currentTimeMillis()

        // 先向下滑 2 屏进入排行榜区域
        repeat(2) {
            if (svc.activePackage() != AlipayPage.PKG) return 0
            Human.swipe(svc, w * 0.5f, h * 0.78f, w * 0.5f, h * 0.24f)
            Human.sleep(900, 1250)
        }

        // 点进「查看更多好友 >」展开完整排行榜
        val moreNode = svc.findNode(AlipayPage.PKG) { n ->
            val t = n.text?.toString().orEmpty()
            t.contains("查看更多好友") || t.contains("查看全部好友")
        }
        if (moreNode != null && moreNode.second.height() > 10 && moreNode.second.top in 150..(h * 0.94f).toInt()) {
            AppLog.i("点击「查看更多好友」")
            Human.tapRect(svc, moreNode.second)
            Human.sleep(1600, 2100)
        }

        for (page in 1..maxScrolls) {
            if (svc.activePackage() != AlipayPage.PKG) break
            val bmp = svc.screenshot() ?: break
            val items = try {
                Vision.ocr(bmp, Rect(0, (h * 0.12f).toInt(), bmp.width, (h * 0.94f).toInt()))
            } finally {
                bmp.recycle()
            }

            val pageEntries = FriendCountdownParser.extractLeaderboardPageCountdowns(
                items = items.map { it.toTextBox() },
                screenWidth = w,
                page = page,
                now = now
            )
            for (entry in pageEntries) {
                found += entry
                AppLog.i("排行榜倒计时: [${entry.friendName}] ${entry.rawText} → ${entry.formatTime()}")
            }

            if (items.any { it.text.contains("没有更多了") || it.text.contains("到底了") }) {
                AppLog.i("排行榜已滑到底部")
                break
            }

            Human.swipe(svc, w * 0.5f, h * 0.80f, w * 0.5f, h * 0.25f)
            Human.sleep(900, 1250)
        }

        if (found.isNotEmpty()) {
            CountdownStore.upsertAll(ctx, found)
            CountdownStore.scheduleNextSnipe(ctx)
        } else {
            AppLog.i("本次排行榜扫描未发现即将成熟的好友倒计时")
        }
        return found.size
    }
}
