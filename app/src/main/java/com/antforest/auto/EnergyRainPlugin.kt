package com.antforest.auto

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PointF
import android.graphics.Rect
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.random.Random

/**
 * M3 能量雨插件（每日 2 次 + 自动赠送预设好友获取第 2 次机会）：
 * - 入口：蚂蚁森林首页「森林广场」原生按钮 `computedList-energyRainEntry`（或 OCR "能量雨"）
 * - 打击：优先用 FastCapture 高速帧流做绿球落点预测（Δy 提前量）；未授权时降级 4 通道错峰扫点
 * - 第 2 次机会：第 1 轮结算后自动点击「送好友机会 / 邀请好友」→ 赠送给预设互助好友 → 自动打完第 2 轮
 */
object EnergyRainPlugin {

    /** 从自己蚂蚁森林首页进入并完成当日剩余能量雨（最多 2 轮）。 */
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
        val fastOk = FastCapture.ensureReady(ctx, 3500L)
        AppLog.i("能量雨: 高速帧流=${if (fastOk) "已启用" else "降级4通道扫点"}")

        for (attempt in 1..2) {
            if (roundsDone >= 2) break

            // 检查今日是否已无机会
            val texts = svc.collectTexts(AlipayPage.PKG)
            val allStr = texts.joinToString("|")
            if (allStr.contains("今日机会已用完") || allStr.contains("明天再来")) {
                AppLog.i("能量雨: 今日机会已用完")
                DailyStateStore.markEnergyRain(ctx, 2)
                break
            }

            // 查找开始按钮
            val started = tapStartButton(svc)
            if (!started) {
                // 如果没看到开始按钮，先看看是不是停留在「送好友机会」页
                if (attempt == 1 && tryInviteFriendForSecondChance(ctx, svc)) {
                    Human.sleep(1800, 2400)
                    if (!tapStartButton(svc)) break
                } else {
                    AppLog.w("能量雨: 未找到开始按钮，结束")
                    break
                }
            }

            AppLog.i("能量雨: 第 ${roundsDone + 1} 轮开始！")
            playOneRound(ctx, svc, useFastCapture = fastOk)
            roundsDone++
            DailyStateStore.markEnergyRain(ctx, roundsDone)
            AppLog.i("能量雨: 第 $roundsDone 轮结束，等待结算...")
            Human.sleep(2600, 3400)

            // 第 1 轮结束后尝试赠送好友获取第 2 次机会
            if (roundsDone < 2) {
                val invited = tryInviteFriendForSecondChance(ctx, svc)
                if (!invited) {
                    AppLog.i("能量雨: 未触发赠送好友流程，检查是否可直接开始下一轮")
                } else {
                    Human.sleep(2000, 2600)
                }
            } else {
                // 第 2 轮结束，关闭结算弹窗
                dismissSettlement(svc)
            }
        }

        return roundsDone - today.energyRainRounds
    }

    private suspend fun enterFromHome(svc: AutoService): Boolean {
        // 1) 优先匹配 M1 实测抓到的原生 WebView 节点 id=computedList-energyRainEntry
        val node = svc.findNode(AlipayPage.PKG) { n ->
            val id = n.viewIdResourceName ?: ""
            val t = n.text?.toString() ?: ""
            id.contains("energyRainEntry") || (t.contains("能量雨") && n.isClickable)
        }
        if (node != null && node.second.width() > 30 && node.second.top > 800) {
            AppLog.i("能量雨: 点击原生入口 [${node.first.text}] @ ${node.second.toShortString()}")
            Human.tapRect(svc, node.second)
            return true
        }

        // 2) 降级 OCR 查找首页下方「能量雨」
        val bmp = svc.screenshot() ?: return false
        return try {
            val h = bmp.height
            val roi = Rect(0, (h * 0.55f).toInt(), bmp.width, (h * 0.96f).toInt())
            val hit = Vision.findOcr(Vision.ocr(bmp, roi), "能量雨")
            if (hit != null) {
                AppLog.i("能量雨: OCR 点击入口 @ ${hit.bounds.toShortString()}")
                Human.tapRect(svc, hit.bounds)
                true
            } else false
        } finally {
            bmp.recycle()
        }
    }

    private suspend fun tapStartButton(svc: AutoService): Boolean {
        val kws = listOf("开始拯救绿色能量", "立即开启", "再来一次", "去拯救", "开始游戏", "开启能量雨")
        val node = svc.findNode(AlipayPage.PKG) { n ->
            val t = n.text?.toString() ?: ""
            kws.any { t.contains(it) }
        }
        if (node != null && node.second.width() > 40) {
            AppLog.i("能量雨: 点击开始 [${node.first.text}]")
            Human.tapRect(svc, node.second)
            return true
        }

        val bmp = svc.screenshot() ?: return false
        return try {
            val hit = Vision.findOcr(Vision.ocr(bmp), *kws.toTypedArray())
            if (hit != null) {
                AppLog.i("能量雨: OCR 点击开始 [${hit.text}]")
                Human.tapRect(svc, hit.bounds)
                true
            } else false
        } finally {
            bmp.recycle()
        }
    }

    /** 执行一轮能量雨（约 16.5 秒）：高速帧流绿球落点预测 或 4 通道错峰扫点。 */
    private suspend fun playOneRound(ctx: Context, svc: AutoService, useFastCapture: Boolean) {
        val dm = ctx.resources.displayMetrics
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()
        val endAt = System.currentTimeMillis() + 16_800L
        var taps = 0

        if (useFastCapture && FastCapture.isReady) {
            val sc = FastCapture.scale.toFloat()
            while (System.currentTimeMillis() < endAt) {
                val frame = FastCapture.grabFrame()
                if (frame != null) {
                    val target = try {
                        findLowestFallingDrop(frame)
                    } finally {
                        frame.recycle()
                    }
                    if (target != null) {
                        // 映射回全屏坐标并叠加下落提前量 Δy≈+85px
                        val fx = (target.x * sc).coerceIn(w * 0.08f, w * 0.92f)
                        val fy = (target.y * sc + 85f).coerceIn(h * 0.22f, h * 0.72f)
                        Human.tap(svc, fx, fy, jitterPx = 8f)
                        taps++
                        delay(Random.nextLong(85L, 135L))
                        continue
                    }
                }
                delay(55L)
            }
        } else {
            // 降级方案：4 通道错峰扫描（覆盖能量雨全部掉落列，带拟人随机抖动）
            val lanes = floatArrayOf(0.18f, 0.39f, 0.61f, 0.82f)
            var idx = 0
            while (System.currentTimeMillis() < endAt) {
                val lx = w * lanes[idx % lanes.size]
                val ly = h * (0.44f + (idx % 3) * 0.055f)
                Human.tap(svc, lx, ly, jitterPx = 18f)
                taps++
                idx++
                delay(Random.nextLong(95L, 145L))
            }
        }
        AppLog.i("能量雨: 本轮共点击 $taps 次")
    }

    /** 在缩略帧 (540x1200) 的掉落区 y∈[0.18, 0.62] 中寻找最靠下的亮绿色能量雨滴。 */
    private fun findLowestFallingDrop(frame: Bitmap): PointF? {
        val fw = frame.width
        val fh = frame.height
        val top = (fh * 0.18f).toInt()
        val bottom = (fh * 0.62f).toInt()
        val left = (fw * 0.08f).toInt()
        val right = (fw * 0.92f).toInt()
        val step = 6
        val hsv = FloatArray(3)
        val row = IntArray(right - left)

        // 从下往上扫描，优先打击即将落出屏幕的能量球
        for (y in bottom - 1 downTo top step step) {
            frame.getPixels(row, 0, right - left, left, y, right - left, 1)
            var runStart = -1
            for (x in row.indices step step) {
                Color.colorToHSV(row[x], hsv)
                val isGreen = hsv[0] in 58f..112f && hsv[1] >= 0.58f && hsv[2] >= 0.68f
                if (isGreen) {
                    if (runStart < 0) runStart = x
                } else if (runStart >= 0) {
                    if (x - runStart >= 18) {
                        return PointF((left + (runStart + x) * 0.5f), y.toFloat())
                    }
                    runStart = -1
                }
            }
            if (runStart >= 0 && row.size - runStart >= 18) {
                return PointF((left + (runStart + row.size) * 0.5f), y.toFloat())
            }
        }
        return null
    }

    /** 第 1 轮结束后尝试「送好友机会 / 邀请好友」获取第 2 次机会。 */
    private suspend fun tryInviteFriendForSecondChance(ctx: Context, svc: AutoService): Boolean {
        val inviteKws = listOf("送好友", "赠送机会", "去赠送", "邀请好友", "送TA机会", "送给好友")
        val inviteNode = svc.findNode(AlipayPage.PKG) { n ->
            val t = n.text?.toString() ?: ""
            inviteKws.any { t.contains(it) }
        }
        val clickedInvite = if (inviteNode != null && inviteNode.second.width() > 30) {
            AppLog.i("能量雨: 点击邀请/赠送按钮 [${inviteNode.first.text}]")
            Human.tapRect(svc, inviteNode.second)
            true
        } else {
            val bmp = svc.screenshot()
            if (bmp != null) {
                try {
                    val hit = Vision.findOcr(Vision.ocr(bmp), *inviteKws.toTypedArray())
                    if (hit != null) {
                        AppLog.i("能量雨: OCR 点击邀请/赠送 [${hit.text}]")
                        Human.tapRect(svc, hit.bounds)
                        true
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
                val friendItem = items.firstOrNull { it.text.contains(targetFriend) }
                if (friendItem != null) {
                    val cy = friendItem.bounds.exactCenterY()
                    val sendBtn = items.firstOrNull {
                        abs(it.bounds.exactCenterY() - cy) < 70f &&
                            it.bounds.left > friendItem.bounds.right &&
                            (it.text.contains("送") || it.text.contains("赠") || it.text.contains("邀请"))
                    }
                    if (sendBtn != null) {
                        AppLog.i("能量雨: 赠送机会给指定好友 [$targetFriend]")
                        Human.tapRect(svc, sendBtn.bounds)
                        true
                    } else {
                        Human.tapRect(svc, friendItem.bounds)
                        true
                    }
                } else {
                    AppLog.w("能量雨: 列表未找到指定好友 [$targetFriend]，改点第一位「送TA机会」")
                    tapFirstSendButton(svc, items)
                }
            } else {
                tapFirstSendButton(svc, items)
            }
        } finally {
            bmp.recycle()
        }

        if (!sent) return false
        Human.sleep(1500, 2200)

        // 处理确认弹窗（如有）
        val confirm = svc.findNode(AlipayPage.PKG) { n ->
            val t = n.text?.toString()?.trim() ?: ""
            t == "确定" || t == "确认赠送" || t == "立即开启" || t == "去开启"
        }
        if (confirm != null && confirm.second.width() > 20) {
            Human.tapRect(svc, confirm.second)
            Human.sleep(1200, 1600)
        }
        return true
    }

    private suspend fun tapFirstSendButton(svc: AutoService, items: List<OcrItem>): Boolean {
        val btn = items.firstOrNull {
            (it.text.contains("送TA") || it.text.contains("赠送") || it.text == "送机会") &&
                it.bounds.left > 500
        } ?: return false
        AppLog.i("能量雨: 点击 [${btn.text}] @ ${btn.bounds.toShortString()}")
        Human.tapRect(svc, btn.bounds)
        return true
    }

    private suspend fun dismissSettlement(svc: AutoService) {
        val close = svc.findNode(AlipayPage.PKG) { n ->
            val t = n.text?.toString() ?: ""
            t.contains("我知道了") || t.contains("开心收下") || t.contains("返回森林")
        }
        if (close != null && close.second.width() > 20) {
            Human.tapRect(svc, close.second)
            Human.sleep(600, 900)
        }
    }
}
