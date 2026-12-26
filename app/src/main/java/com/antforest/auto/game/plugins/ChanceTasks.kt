package com.antforest.auto.game.plugins

import android.content.Context
import android.graphics.Rect
import com.antforest.auto.AutoService
import com.antforest.auto.alipay.AlipayPage
import com.antforest.auto.alipay.ForestNavigator
import com.antforest.auto.core.AppLog
import com.antforest.auto.game.ChancePolicy
import com.antforest.auto.game.ChancePolicy.Box
import com.antforest.auto.game.ChancePolicy.Theme
import com.antforest.auto.game.DailyRewardsPolicy
import com.antforest.auto.vision.Vision
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

internal object ChanceTasks {
    private fun snapshot(svc: AutoService): List<Box> {
        if (svc.activePackage() != AlipayPage.PKG) return emptyList()
        return svc.findAllNodes(AlipayPage.PKG, limit = 600) {
            !it.text.isNullOrBlank() || !it.contentDescription.isNullOrBlank()
        }.mapNotNull { (node, rect) ->
            if (rect.isEmpty) return@mapNotNull null
            val text = (node.text?.toString()?.takeIf { it.isNotBlank() }
                ?: node.contentDescription.toString()).replace(" ", "").trim()
            Box(text, rect.centerX(), rect.centerY(), rect.width(), rect.height())
        }
    }

    fun isOpen(svc: AutoService) = ChancePolicy.isPage(snapshot(svc))

    private suspend fun enter(svc: AutoService, w: Int, h: Int): Boolean {
        if (!DailyRewardsPlugin.openDrawer(svc)) return false
        DailyRewardsPlugin.scrollDrawerToTop(svc, w, h)
        val bmp = svc.screenshot() ?: return false
        val entry = try {
            Vision.ocr(bmp, Rect(w * 68 / 100, h / 6, w, h * 39 / 100)).firstOrNull {
                DailyRewardsPolicy.isLotteryEntryLabel(it.text.filter { c -> c.isLetter() })
            }?.bounds
        } finally {
            bmp.recycle()
        }
        if (entry == null || !DailyRewardsPlugin.isDrawerOpen(svc)) {
            AppLog.w("赚次数：未确认右上角入口")
            return false
        }
        if (!svc.tap(entry.exactCenterX(), entry.exactCenterY())) return false
        repeat(12) {
            delay(650)
            if (ChancePolicy.isPage(snapshot(svc))) return true
        }
        return false
    }

    // 两个主题按钮没有文本，通过相邻且等宽的顶部标签定位，切换后再核对公益林名称。
    private suspend fun select(svc: AutoService, w: Int, h: Int, target: Theme): Boolean {
        val initial = ChancePolicy.theme(snapshot(svc)) ?: return false
        if (initial == target) return true
        repeat(3) {
            val boxes = snapshot(svc)
            if (ChancePolicy.theme(boxes) != initial) return false
            val header = boxes.first { it.text == "明细" }
            if (header.y < h * .61f) {
                svc.swipe(w * .46f, h * .36f, w * .46f, h * .92f, 500)
                delay(1400)
            } else {
                val tabs = svc.findAllNodes(AlipayPage.PKG, limit = 500) {
                    it.className?.toString()?.endsWith("TextView") == true && it.text.isNullOrBlank()
                }.map { it.second }.filter {
                    it.centerY() in h / 14..h / 6 && it.width() in w * 30 / 100..w * 37 / 100 &&
                        it.height() in w / 14..w / 8
                }.distinct().sortedBy { it.left }
                if (tabs.size != 2 || abs(tabs[0].right - tabs[1].left) > w / 50 ||
                    abs(tabs[0].top - tabs[1].top) > 5 || abs(tabs[1].left - w / 2) > w / 25) return false
                val tab = tabs[if (target == Theme.SNOW) 0 else 1]
                if (!svc.tap(tab.exactCenterX(), tab.exactCenterY())) return false
                delay(1800)
                return ChancePolicy.theme(snapshot(svc)) == target
            }
        }
        return false
    }

    suspend fun run(ctx: Context, svc: AutoService): Boolean {
        val dm = ctx.resources.displayMetrics
        val w = dm.widthPixels
        val h = dm.heightPixels
        AppLog.i("赚次数：开始")
        if (!isOpen(svc) && !enter(svc, w, h)) return false
        val result = withTimeoutOrNull(490_000L) {
            var complete = true
            for (theme in Theme.entries) {
                AppLog.i("赚次数：检查 " + theme.marker)
                if (!select(svc, w, h, theme) || !collect(ctx, svc, w, h, theme)) complete = false
            }
            complete
        } == true
        if (ChancePolicy.isPage(snapshot(svc))) {
            svc.back()
            delay(1400)
            DailyRewardsPlugin.closeDrawer(svc)
        }
        AppLog.i("赚次数：任务列表已完成=$result")
        return result
    }

    private suspend fun collect(ctx: Context, svc: AutoService, w: Int, h: Int, theme: Theme): Boolean {
        val attempted = mutableSetOf<String>()
        var scrolls = 0
        repeat(22) {
            delay(900)
            if (!select(svc, w, h, theme)) return false
            val boxes = snapshot(svc)
            if (ChancePolicy.theme(boxes) != theme) return false
            val bottom = boxes.any { "更新任务" in it.text && it.height > w / 45 && it.y < h * 96 / 100 }
            val actions = ChancePolicy.actions(boxes, w, h)
            val next = actions.firstOrNull { it.key !in attempted }
            if (next == null) {
                if (bottom) {
                    AppLog.i("赚次数：待处理按钮 " + actions.map { it.key })
                    return actions.isEmpty() && boxes.any { it.text == "已完成" || it.text == "已领取" || it.text == "已达上限" }
                }
                if (++scrolls > 3) return false
                svc.swipe(w * .47f, h * .90f, w * .47f, h * .47f, 550)
                delay(750)
                return@repeat
            }
            // 页面可能在返回时滚动，必须重新识别同一行再点击。
            delay(350)
            val fresh = snapshot(svc)
            if (ChancePolicy.theme(fresh) != theme) return false
            val current = ChancePolicy.actions(fresh, w, h).firstOrNull {
                it.key == next.key && abs(it.button.y - next.button.y) < 8
            } ?: return@repeat
            attempted += current.key
            AppLog.i("赚次数：${current.key} 停留${current.seconds}秒")
            if (!svc.tap(current.button.x.toFloat(), current.button.y.toFloat())) return false
            delay(2200)
            if (current.seconds > 0) {
                if ("森林市集" in current.title && current.button.text == "去逛逛") {
                    // 市集倒计时只有持续滑动浏览时才推进。
                    delay(2000)
                    for (step in 0 until current.seconds) {
                        val page = snapshot(svc)
                        if (svc.activePackage() != AlipayPage.PKG || ChancePolicy.isPage(page) ||
                            page.any { "关闭奖励弹窗" in it.text }) break
                        val from = if (step % 6 < 3) .76f else .42f
                        svc.swipe(w * .48f, h * from, w * .48f, h * (1.18f - from), 850)
                        delay(350)
                    }
                    delay(1200)
                } else {
                    delay(current.seconds * 1000L)
                }
                if (!ChancePolicy.isPage(snapshot(svc))) {
                    val pkg = svc.activePackage()
                    if (pkg != AlipayPage.PKG && pkg != "com.taobao.taobao" && pkg != "com.miui.securitycenter") return false
                    if (pkg == AlipayPage.PKG && current.button.text == "马上玩") {
                        // 小游戏会拦截系统返回，使用小程序右上角「更多」旁的「关闭」。
                        val page = snapshot(svc)
                        val close = page.firstOrNull { it.text == "关闭" && it.x > .85f * w &&
                            it.y < .14f * h && it.width < .17f * w && it.height < .15f * w }
                        if (close != null && page.any { it.text == "更多" &&
                                it.x in (close.x - w / 5) until close.x && abs(it.y - close.y) < w / 30 }) {
                            svc.tap(close.x.toFloat(), close.y.toFloat())
                        } else svc.back()
                    } else if (!DailyRewardsPlugin.isDrawerOpen(svc)) svc.back()
                    delay(1600)
                    // 淘宝可能先返回支付宝的跳转页，确认页面后才再退一层。
                    if (pkg == "com.taobao.taobao" && svc.activePackage() == pkg) {
                        if (!ForestNavigator.openOwnForest(ctx, svc).entered || !enter(svc, w, h)) return false
                    }
                    val bridge = snapshot(svc)
                    if (!ChancePolicy.isPage(bridge) && bridge.any { it.text == "正在跳转" } &&
                        bridge.any { it.text == "打开淘宝" || it.text == "下载淘宝" }) {
                        svc.back()
                        delay(1800)
                    }
                    var polls = 0
                    while (!isOpen(svc) && polls++ < 10) delay(650)
                    if (!isOpen(svc) && !(DailyRewardsPlugin.isDrawerOpen(svc) && enter(svc, w, h))) {
                        AppLog.w("赚次数：返回后未识别到列表，停止操作")
                        return false
                    }
                }
            }
            scrolls = 0
        }
        return false
    }
}
