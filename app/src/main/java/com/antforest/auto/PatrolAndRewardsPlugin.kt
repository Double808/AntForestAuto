package com.antforest.auto

import android.content.Context
import android.graphics.Rect

/**
 * M3 保护地巡护 & 日常领奖励插件：
 * 1) 保护地巡护：从首页点击「保护地」或「你守护的保护地出现小动物>>」，自动循环点击巡护/收拼图/领奖励直至次数用完
 * 2) 日常领奖励：点击首页「领奖励」按钮，自动领取任务面板内所有可领取的签到与活力值奖励
 */
object PatrolAndRewardsPlugin {

    /** 执行每日保护地巡护。 */
    suspend fun runPatrol(ctx: Context, svc: AutoService): Boolean {
        if (DailyStateStore.read(ctx).patrolDone) {
            AppLog.i("保护地巡护: 今日已完成，跳过")
            return false
        }

        val entered = enterPatrolFromHome(ctx, svc)
        if (!entered) {
            AppLog.w("保护地巡护: 未找到首页入口，跳过")
            return false
        }
        Human.sleep(2400, 3200)

        val actionKws = listOf(
            "开始巡护", "继续巡护", "派动物巡护", "去巡护",
            "开心收下", "收下拼图", "领取奖励", "立即领取", "我知道了", "继续前进"
        )
        var actions = 0

        for (step in 1..10) {
            val texts = svc.collectTexts(AlipayPage.PKG)
            val all = texts.joinToString("|")
            if (all.contains("今日巡护次数已用完") || all.contains("明天再来") || all.contains("已无巡护机会")) {
                AppLog.i("保护地巡护: 今日次数已用完")
                DailyStateStore.markPatrol(ctx)
                break
            }

            // 优先查原生/WebView 按钮节点
            val node = svc.findNode(AlipayPage.PKG) { n ->
                val t = n.text?.toString()?.trim() ?: ""
                actionKws.any { t.contains(it) } && n.isClickable
            }
            if (node != null && node.second.width() > 30 && node.second.height() > 20) {
                AppLog.i("保护地巡护 第${step}步: 点击 [${node.first.text}]")
                Human.tapRect(svc, node.second)
                actions++
                Human.sleep(1600, 2300)
                continue
            }

            // 降级 OCR 查找按钮
            val bmp = svc.screenshot() ?: break
            val hit = try {
                Vision.findOcr(Vision.ocr(bmp), *actionKws.toTypedArray())
            } finally {
                bmp.recycle()
            }
            if (hit != null) {
                AppLog.i("保护地巡护 第${step}步: OCR 点击 [${hit.text}]")
                Human.tapRect(svc, hit.bounds)
                actions++
                Human.sleep(1600, 2300)
            } else {
                AppLog.i("保护地巡护: 未发现更多可交互按钮，结束 (共执行 $actions 步)")
                if (actions > 0) DailyStateStore.markPatrol(ctx)
                break
            }
        }
        return actions > 0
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
                // 比例兜底（基于 m1_forest.png 实测左侧保护地位置）
                val pt = Vision.pt(w, h, 0.14f, 0.54f)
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
