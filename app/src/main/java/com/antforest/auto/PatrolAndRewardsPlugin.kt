package com.antforest.auto

import android.content.Context
import android.graphics.Rect

/**
 * M3 保护地巡护 & 日常领奖励插件：
 * 1) 保护地巡护：从首页点击「保护地」或「你守护的保护地出现小动物>>」，自动循环点击巡护/收拼图/领奖励直至次数用完
 * 2) 日常领奖励：点击首页「领奖励」按钮，自动领取任务面板内所有可领取的签到与活力值奖励
 */
object PatrolAndRewardsPlugin {

    /** 执行每日保护地巡护（实测新版为掷骰子式「Go!」按钮，右上角「×N」为剩余步数）。 */
    suspend fun runPatrol(ctx: Context, svc: AutoService): Boolean {
        if (DailyStateStore.read(ctx).patrolDone) {
            AppLog.i("保护地巡护: 今日已完成，跳过")
            return false
        }
        if (!enterPatrolFromHome(ctx, svc)) {
            AppLog.w("保护地巡护: 未找到首页入口，跳过")
            return false
        }
        Human.sleep(2600, 3300)

        val popupKws = listOf("开心收下", "收下拼图", "领取奖励", "立即领取", "我知道了", "继续前进", "收下", "好的")
        val progress = PatrolProgress()
        var rolls = 0
        for (step in 1..30) {
            if (svc.activePackage() != AlipayPage.PKG) break
            val texts = svc.collectTexts(AlipayPage.PKG)
            if (texts.any { it.contains("今日巡护次数已用完") || it.contains("已无巡护机会") }) {
                DailyStateStore.markPatrol(ctx)
                break
            }
            // 1) 先清理弹窗
            val popup = svc.findNode(AlipayPage.PKG) { n ->
                val t = n.text?.toString()?.trim() ?: ""
                t in popupKws && n.isVisibleToUser
            }
            if (popup != null && popup.second.width() > 30) {
                AppLog.i("保护地巡护: 关闭弹窗 [${popup.first.text}]")
                Human.tapRect(svc, popup.second)
                Human.sleep(1200, 1700)
                continue
            }

            val go = svc.findNode(AlipayPage.PKG) {
                it.isVisibleToUser && it.isClickable && it.contentDescription?.toString() == "GO"
            }?.second?.takeIf { it.width() > 30 && it.height() > 20 }
            val bmp = svc.screenshot() ?: break
            val items = try {
                val w = bmp.width
                val h = bmp.height
                // 实机角标跨过 GO 的上边缘，排除下方奖励和伙伴数量。
                val roi = if (go != null) Rect(
                    go.centerX(), go.top - go.height() / 3, go.right + go.width() / 8, go.top + go.height() / 3
                ) else Rect(w / 4, h * 70 / 100, w * 78 / 100, h * 84 / 100)
                Vision.ocr(bmp, roi)
            } finally {
                bmp.recycle()
            }
            val target = go ?: items.firstOrNull {
                it.text.trimEnd('!', '！').equals("Go", ignoreCase = true)
            }?.bounds
            val stepsLeft = GameLabels.steps(items.map { it.text })
            AppLog.i("保护地巡护: 剩余步数=${stepsLeft ?: "?"} Go按钮=${target != null}")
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
            Human.sleep(3000, 3800) // 等待角色行走动画
        }
        return rolls > 0
    }

    private suspend fun enterPatrolFromHome(ctx: Context, svc: AutoService): Boolean {
        // 1) 优先点击森林动态里「你守护的保护地出现小动物>>」或「保护地」节点
        val node = svc.findNode(AlipayPage.PKG) { n ->
            val t = n.text?.toString() ?: ""
            t.contains("保护地出现小动物") || t == "保护地"
        }
        if (node != null && node.second.width() > 30 && node.second.top in 200..2200) {
            AppLog.i("保护地巡护: 点击节点 [${node.first.text}]")
            Human.tapRect(svc, node.second)
            return true
        }

        // 2) OCR 查找 Canvas 左侧「保护地」入口（实测位于 x∈[0.02, 0.35], y∈[0.48, 0.62]）
        val bmp = svc.screenshot() ?: return false
        return try {
            val w = bmp.width; val h = bmp.height
            val roi = Rect(0, (h * 0.46f).toInt(), (w * 0.42f).toInt(), (h * 0.64f).toInt())
            val hit = Vision.findOcr(Vision.ocr(bmp, roi), "保护地")
            if (hit != null) {
                AppLog.i("保护地巡护: OCR 点击「保护地」@ ${hit.bounds.toShortString()}")
                Human.tapRect(svc, hit.bounds)
                true
            } else {
                // 比例兜底（红米实测首页左侧「保护地」木牌中心 (126,1266)）
                val pt = Vision.pt(w, h, 0.117f, 0.527f)
                AppLog.i("保护地巡护: 比例兜底点击 (${pt.x.toInt()},${pt.y.toInt()})")
                Human.tap(svc, pt.x, pt.y)
                true
            }
        } finally {
            bmp.recycle()
        }
    }

    /** 执行蚂蚁森林首页「领奖励」（每日签到、活力值奖励领取）。 */
    suspend fun runDailyRewards(ctx: Context, svc: AutoService): Int {
        if (DailyStateStore.read(ctx).rewardsDone) {
            AppLog.i("日常领奖励: 今日已完成，跳过")
            return 0
        }

        val bmp = svc.screenshot() ?: return 0
        val clickedEntry = try {
            val w = bmp.width; val h = bmp.height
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
        val claimKws = listOf("领取", "签到", "立即领取", "去领取", "开心收下")
        for (round in 1..6) {
            val btn = svc.findNode(AlipayPage.PKG) { n ->
                val t = n.text?.toString()?.trim() ?: ""
                claimKws.any { t == it || (t.length <= 5 && t.contains(it)) } &&
                    !t.contains("已领取") && !t.contains("已签到") && n.isClickable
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
