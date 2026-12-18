package com.antforest.auto

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.random.Random

/**
 * M3 打地鼠插件（蚂蚁森林首页「森林广场」原生入口 `computedList-whackMoleEntry` / "1 赚能量"）：
 * - 进入后识别「开始 / 开始游戏 / 再来一次」按钮
 * - 使用 3×3 洞口网格帧差检测（FastCapture 高速帧流 <15ms/帧）：
 *   采样开局基线画面，每帧比对 9 个洞口区域的像素平均亮度/色差变化，
 *   一旦某洞口突变（地鼠冒头）立即拟人化点击；未启用高速截屏时自动降级为轮询网格点击。
 * - 游戏结束后自动领取奖励并标记今日完成。
 */
object WhackMolePlugin {

    suspend fun run(ctx: Context, svc: AutoService): Boolean {
        if (DailyStateStore.read(ctx).whackMoleDone) {
            AppLog.i("打地鼠: 今日已完成，跳过")
            return false
        }

        if (!enterFromHome(svc)) {
            AppLog.w("打地鼠: 未找到首页入口 (computedList-whackMoleEntry)，跳过")
            return false
        }
        Human.sleep(2400, 3200)

        // 检查是否今日次数已用完
        val texts = svc.collectTexts(AlipayPage.PKG).joinToString("|")
        if (texts.contains("今日次数已用完") || texts.contains("明日再来") || texts.contains("明天再来")) {
            AppLog.i("打地鼠: 今日次数已用完")
            DailyStateStore.markWhackMole(ctx)
            return false
        }

        val fastOk = FastCapture.ensureReady(ctx, 3500L)
        val started = tapStartButton(svc)
        if (!started) {
            AppLog.w("打地鼠: 未识别到开始按钮，先保存现场截图便于后续校准")
            TaskRunner.dumpCurrent(ctx, "whack_mole_page")
            return false
        }

        AppLog.i("打地鼠: 游戏开始！(高速帧差=$fastOk)")
        Human.sleep(450, 650)
        playGridLoop(ctx, svc, useFastCapture = fastOk)

        // 等待结算并领取奖励
        Human.sleep(2200, 3000)
        collectRewardModal(svc)
        DailyStateStore.markWhackMole(ctx)
        AppLog.i("打地鼠: 本轮完成并已记录今日完成状态")
        return true
    }

    private suspend fun enterFromHome(svc: AutoService): Boolean {
        val node = svc.findNode(AlipayPage.PKG) { n ->
            val id = n.viewIdResourceName ?: ""
            val t = n.text?.toString() ?: ""
            id.contains("whackMoleEntry") || (t.contains("打地鼠") && n.isClickable)
        }
        if (node != null && node.second.width() > 30 && node.second.top > 800) {
            AppLog.i("打地鼠: 点击原生入口 [${node.first.text}] @ ${node.second.toShortString()}")
            Human.tapRect(svc, node.second)
            return true
        }
        return false
    }

    private suspend fun tapStartButton(svc: AutoService): Boolean {
        val kws = listOf("开始游戏", "立即开始", "开始打地鼠", "开始挑战", "再来一次", "开始")
        val node = svc.findNode(AlipayPage.PKG) { n ->
            val t = n.text?.toString()?.trim() ?: ""
            kws.any { t == it || (it.length >= 3 && t.contains(it)) }
        }
        if (node != null && node.second.width() > 40) {
            AppLog.i("打地鼠: 点击开始 [${node.first.text}]")
            Human.tapRect(svc, node.second)
            return true
        }
        val bmp = svc.screenshot() ?: return false
        return try {
            val hit = Vision.findOcr(Vision.ocr(bmp), *kws.toTypedArray())
            if (hit != null) {
                AppLog.i("打地鼠: OCR 点击开始 [${hit.text}]")
                Human.tapRect(svc, hit.bounds)
                true
            } else false
        } finally {
            bmp.recycle()
        }
    }

    /** 3×3 网格帧差打击循环（约 22 秒）。 */
    private suspend fun playGridLoop(ctx: Context, svc: AutoService, useFastCapture: Boolean) {
        val dm = ctx.resources.displayMetrics
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()
        val endAt = System.currentTimeMillis() + 22_000L
        var hits = 0

        // 3×3 洞口中心比例坐标（覆盖常规打地鼠画布 x∈[0.14, 0.86], y∈[0.36, 0.72]）
        val cols = floatArrayOf(0.22f, 0.50f, 0.78f)
        val rows = floatArrayOf(0.42f, 0.56f, 0.70f)

        if (useFastCapture && FastCapture.isReady) {
            val baseFrame = FastCapture.grabFrame()
            val baseSig = baseFrame?.let { sampleGridColors(it, cols, rows) }
            baseFrame?.recycle()

            if (baseSig != null) {
                val lastTapMs = LongArray(9)
                while (System.currentTimeMillis() < endAt) {
                    val frame = FastCapture.grabFrame()
                    if (frame != null) {
                        val curSig = try {
                            sampleGridColors(frame, cols, rows)
                        } finally {
                            frame.recycle()
                        }
                        val now = System.currentTimeMillis()
                        var bestIdx = -1
                        var bestDiff = 38 // 像素通道差阈值
                        for (i in 0 until 9) {
                            if (now - lastTapMs[i] < 420L) continue
                            val diff = colorDiff(baseSig[i], curSig[i])
                            if (diff > bestDiff) {
                                bestDiff = diff
                                bestIdx = i
                            }
                        }
                        if (bestIdx >= 0) {
                            val r = bestIdx / 3
                            val c = bestIdx % 3
                            Human.tap(svc, w * cols[c], h * rows[r], jitterPx = 14f)
                            lastTapMs[bestIdx] = System.currentTimeMillis()
                            hits++
                            delay(Random.nextLong(90L, 140L))
                            continue
                        }
                    }
                    delay(55L)
                }
                AppLog.i("打地鼠: 高速帧差模式共击打 $hits 次")
                return
            }
        }

        // 降级模式：随机顺序轮询 9 个洞口
        var idx = 0
        while (System.currentTimeMillis() < endAt) {
            val cell = idx % 9
            Human.tap(svc, w * cols[cell % 3], h * rows[cell / 3], jitterPx = 16f)
            hits++
            idx++
            delay(Random.nextLong(110L, 165L))
        }
        AppLog.i("打地鼠: 降级网格模式共击打 $hits 次")
    }

    /** 采样 9 个洞口中心小块 (5×5) 的平均 RGB 颜色特征。 */
    private fun sampleGridColors(bmp: Bitmap, cols: FloatArray, rows: FloatArray): IntArray {
        val out = IntArray(9)
        var k = 0
        for (ry in rows) {
            for (rx in cols) {
                val cx = (bmp.width * rx).toInt().coerceIn(6, bmp.width - 7)
                val cy = (bmp.height * ry).toInt().coerceIn(6, bmp.height - 7)
                var sr = 0; var sg = 0; var sb = 0; var n = 0
                for (dy in -4..4 step 2) {
                    for (dx in -4..4 step 2) {
                        val p = bmp.getPixel(cx + dx, cy + dy)
                        sr += Color.red(p); sg += Color.green(p); sb += Color.blue(p); n++
                    }
                }
                out[k++] = Color.rgb(sr / n, sg / n, sb / n)
            }
        }
        return out
    }

    private fun colorDiff(c1: Int, c2: Int): Int =
        (abs(Color.red(c1) - Color.red(c2)) +
            abs(Color.green(c1) - Color.green(c2)) +
            abs(Color.blue(c1) - Color.blue(c2))) / 3

    private suspend fun collectRewardModal(svc: AutoService) {
        val kws = listOf("开心收下", "领取奖励", "收下能量", "我知道了", "确定")
        repeat(2) {
            val btn = svc.findNode(AlipayPage.PKG) { n ->
                val t = n.text?.toString() ?: ""
                kws.any { t.contains(it) }
            }
            if (btn != null && btn.second.width() > 20) {
                AppLog.i("打地鼠: 点击结算按钮 [${btn.first.text}]")
                Human.tapRect(svc, btn.second)
                Human.sleep(800, 1200)
            }
        }
    }
}
