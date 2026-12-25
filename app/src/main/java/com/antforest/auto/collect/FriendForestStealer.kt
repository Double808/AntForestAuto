package com.antforest.auto.collect

import android.content.Context
import android.graphics.Rect
import com.antforest.auto.AutoService
import com.antforest.auto.alipay.AlipayPage
import com.antforest.auto.alipay.AuthGuard
import com.antforest.auto.alipay.ForestNavigator
import com.antforest.auto.alipay.PageState
import com.antforest.auto.core.AppLog
import com.antforest.auto.core.Human
import com.antforest.auto.data.Config
import com.antforest.auto.data.CountdownStore
import com.antforest.auto.domain.countdown.FriendCountdownParser
import com.antforest.auto.vision.Vision

data class FriendStealResult(
    val visits: Int,
    val clicks: Int,
    val verifyAborted: Boolean
)

/**
 * 好友森林连续巡游偷取引擎：
 * - 从自己首页进入首位可偷好友（带淘宝跳转拦截保护）
 * - 优先使用右侧黄色「一键收」并按双击卡策略二次复查，缺失时降级逐球收取
 * - 顺手采集好友树冠「还剩 MM:SS」倒计时写入 [CountdownStore]
 * - 标题栏防跑偏自愈 + 原地死循环检测与弹窗解围
 */
object FriendForestStealer {

    suspend fun stealFriends(
        ctx: Context,
        svc: AutoService,
        doubleClickHint: Boolean,
        maxFriends: Int = 25
    ): FriendStealResult {
        var visits = 0
        var clicks = 0
        var doubleClick = doubleClickHint
        var lastFriendTitle = ""
        var sameFriendCount = 0

        if (!enterFirstFriendFromOwn(svc)) return FriendStealResult(0, 0, false)

        for (step in 1..maxFriends) {
            val texts = svc.collectTexts(AlipayPage.PKG)
            val state = AlipayPage.classify(svc.activePackage(), texts)
            if (state == PageState.VERIFY) {
                AppLog.w("偷好友中断：检测到安全验证")
                AuthGuard.markVerifyCooldown(ctx)
                return FriendStealResult(visits, clicks, true)
            }
            if (state != PageState.FOREST && state != PageState.ALIPAY_OTHER) {
                AppLog.w("偷好友中断：离开支付宝 ($state)")
                break
            }

            val title = ForestNavigator.readPageTitle(svc)
            if (AlipayPage.isOwnForestTitle(title) && texts.any { it.contains("森林广场") }) {
                AppLog.i("已回到自己森林，结束偷取")
                break
            }

            // 防跑偏校验：如果不是好友森林页（如误点进 1v1 挑战/神奇海洋/证书页），立刻返回恢复
            if (title.isNotEmpty() && !AlipayPage.isFriendForestTitle(title)) {
                AppLog.w("检测到跑偏页面 [title=$title]，执行返回恢复")
                svc.back()
                Human.sleep(1200, 1600)
                val recoveredTitle = ForestNavigator.readPageTitle(svc)
                if (!AlipayPage.isFriendForestTitle(recoveredTitle)) {
                    AppLog.w("返回后仍不在好友页 [title=$recoveredTitle]，结束本轮偷取")
                    break
                }
            }

            val rawTitle = ForestNavigator.readPageTitle(svc)
            val curTitle = rawTitle.ifEmpty { "好友#$step" }
            val friendName = AlipayPage.extractFriendName(rawTitle, step)

            // 防原地死循环：首次停留在同一好友时先尝试关闭可能存在的弹窗并重试切换；连续 2 次仍未切换再判定结束
            if (curTitle == lastFriendTitle) {
                sameFriendCount++
                if (sameFriendCount == 1) {
                    AppLog.w("停留在 [$friendName]，尝试关闭可能存在的弹窗并重试切换下一位好友")
                    FriendPopupDismissal.dismissIfPresent(svc, forceBackIfNone = true)
                    val afterTitle = ForestNavigator.readPageTitle(svc)
                    if (AlipayPage.isOwnForestTitle(afterTitle)) {
                        AppLog.i("关闭弹窗返回后已回到自己森林，结束偷取")
                        break
                    }
                    if (afterTitle == curTitle || afterTitle.isEmpty()) {
                        if (!goToNextFriend(svc)) break
                        Human.sleep(2000, 2700)
                    }
                    continue
                }
                AppLog.i("连续停留在 [$friendName]，判定已无更多可偷好友，结束偷取")
                break
            } else {
                lastFriendTitle = curTitle
                sameFriendCount = 0
            }

            if (!doubleClick && texts.any { it.contains("双击") }) {
                doubleClick = true
                AppLog.i("好友页检测到双击卡生效")
            }

            visits++
            val c = collectFriendForestSmart(ctx, svc, friendName, doubleClick)
            clicks += c
            AppLog.i("好友 #$visits [$friendName] 完成: 点击 $c 次 (双击卡=$doubleClick)")

            Human.sleep(450, 750)
            if (!goToNextFriend(svc)) break
            Human.sleep(2000, 2700)
        }

        CountdownStore.scheduleNextSnipe(ctx)
        return FriendStealResult(visits, clicks, false)
    }

    private suspend fun collectFriendForestSmart(
        ctx: Context,
        svc: AutoService,
        friendName: String,
        doubleClick: Boolean
    ): Int {
        val bmp = svc.screenshot() ?: return 0
        val w = bmp.width
        val h = bmp.height
        val oneKeyBtn: Rect?

        try {
            // A) 顺手扫描树冠天空区的「还剩 MM:SS」未成熟倒计时球
            val skyRoi = Rect((w * 0.06f).toInt(), (h * 0.19f).toInt(), (w * 0.94f).toInt(), (h * 0.36f).toInt())
            val skyOcr = Vision.ocr(bmp, skyRoi)
            val earliest = FriendCountdownParser.extractTreeEarliestCountdown(
                friendName = friendName,
                skyItems = skyOcr.map { it.toTextBox() },
                now = System.currentTimeMillis()
            )
            if (earliest != null) {
                CountdownStore.upsertAll(ctx, listOf(earliest))
                AppLog.i("好友 [$friendName] 树上发现倒计时: ${earliest.rawText} → ${earliest.formatTime()}")
            }

            // B) 识别右侧「一键收」按钮（实测位于 x∈[0.65, 1.0], y∈[0.48, 0.66]，避开上方 1v1 挑战 y≈0.41）
            val rightRoi = Rect((w * 0.65f).toInt(), (h * 0.48f).toInt(), w, (h * 0.68f).toInt())
            val rightOcr = Vision.ocr(bmp, rightRoi)
            oneKeyBtn = Vision.findOcr(rightOcr, "一键收", "一键收取")?.bounds
        } finally {
            bmp.recycle()
        }

        if (oneKeyBtn != null) {
            val allowSecondCheck = DoubleClickPolicy.shouldVerifySecondOneKey(
                doubleClickActive = doubleClick,
                mode = Config.doubleClickModeEnum(ctx)
            )
            AppLog.i(
                "好友 [$friendName] 命中「一键收」@ ${oneKeyBtn.toShortString()}，" +
                    "执行第1次收取 (双击卡=$doubleClick, 二次复查=$allowSecondCheck)"
            )
            Human.tapRect(svc, oneKeyBtn)
            var clicks = 1
            if (allowSecondCheck) {
                Human.sleep(950, 1250)
                if (svc.activePackage() == AlipayPage.PKG) {
                    val bmp2 = svc.screenshot()
                    val secondBtn = if (bmp2 != null) {
                        try {
                            val r2 = Rect(
                                (bmp2.width * 0.65f).toInt(),
                                (bmp2.height * 0.48f).toInt(),
                                bmp2.width,
                                (bmp2.height * 0.68f).toInt()
                            )
                            Vision.findOcr(Vision.ocr(bmp2, r2), "一键收", "一键收取")?.bounds
                        } finally {
                            bmp2.recycle()
                        }
                    } else null
                    if (secondBtn != null) {
                        Human.tapRect(svc, secondBtn)
                        clicks++
                        AppLog.i("好友 [$friendName] 复查仍存在「一键收」，完成第2次收取")
                    } else {
                        AppLog.i("好友 [$friendName] 复查「一键收」已消失，本次仅收取1次")
                    }
                }
            }
            return clicks
        }

        AppLog.i("好友 [$friendName] 未见「一键收」，降级逐球收取")
        return OwnForestCollector.collectEnergyBalls(svc, isFriend = true, doubleClick = doubleClick)
    }

    private suspend fun enterFirstFriendFromOwn(svc: AutoService): Boolean {
        repeat(3) { attempt ->
            if (svc.activePackage() != AlipayPage.PKG && !ForestNavigator.dismissTaobaoPrompt(svc)) return false
            val bmp = svc.screenshot() ?: return false
            val hit = try {
                val roi = Rect(bmp.width * 55 / 100, bmp.height * 56 / 100, bmp.width, bmp.height * 75 / 100)
                Vision.findOcr(Vision.ocr(bmp, roi), "找能量")
            } finally {
                bmp.recycle()
            }
            if (hit != null && svc.activePackage() == AlipayPage.PKG) {
                AppLog.i("首页识别到找能量，点击入口")
                if (Human.tapRect(svc, hit.bounds)) {
                    Human.sleep(2000, 2700)
                    if (!ForestNavigator.dismissTaobaoPrompt(svc)) return svc.activePackage() == AlipayPage.PKG
                }
            }
            if (attempt < 2) Human.sleep(700, 1000)
        }
        AppLog.w("未确认找能量入口，跳过好友收取")
        return false
    }

    private suspend fun goToNextFriend(svc: AutoService): Boolean {
        val bmp = svc.screenshot() ?: return false
        val w = bmp.width
        val h = bmp.height
        return try {
            val midOcr = Vision.ocr(bmp, Rect(0, (h * 0.35f).toInt(), w, (h * 0.96f).toInt()))
            if (midOcr.any { item -> FriendPopupDismissal.isRevivePopupText(item.text) }) {
                AppLog.w("切好友前 OCR 检测到复活/阻塞弹窗，先关闭再切换")
                val ocrDismiss = midOcr.firstOrNull { FriendPopupDismissal.isExactDismissLabel(it.text) }
                if (ocrDismiss != null) {
                    Human.tapRect(svc, ocrDismiss.bounds)
                    Human.sleep(650, 950)
                } else {
                    FriendPopupDismissal.dismissIfPresent(svc, forceBackIfNone = true)
                }
                val afterTitle = ForestNavigator.readPageTitle(svc)
                if (AlipayPage.isOwnForestTitle(afterTitle)) {
                    AppLog.i("关闭弹窗后已回到自己森林，结束偷取")
                    return false
                }
                Human.swipe(svc, w * 0.5f, h * 0.78f, w * 0.5f, h * 0.22f, 280, 420)
                return true
            }
            if (midOcr.any {
                    it.text.contains("没有更多") || it.text.contains("能量已被收完") || it.text.contains("返回我的森林")
                }
            ) {
                AppLog.i("检测到没有更多可收好友")
                return false
            }
            if (midOcr.any { it.text.contains("上划找更多") || it.text.contains("上滑找更多") }) {
                AppLog.i("上划切换下一位好友")
                Human.swipe(svc, w * 0.5f, h * 0.78f, w * 0.5f, h * 0.22f, 280, 420)
                return true
            }
            val findBtn = Vision.findOcr(midOcr.filter { it.bounds.left > w * 0.5f }, "找能量", "再逛", "逛一逛")
            if (findBtn != null) {
                AppLog.i("点击「${findBtn.text}」@ ${findBtn.bounds.toShortString()}")
                Human.tapRect(svc, findBtn.bounds)
                return true
            }
            AppLog.i("兜底上划切换下一位好友")
            Human.swipe(svc, w * 0.5f, h * 0.78f, w * 0.5f, h * 0.22f, 280, 420)
            true
        } finally {
            bmp.recycle()
        }
    }
}
