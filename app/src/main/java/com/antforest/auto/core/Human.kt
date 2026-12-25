package com.antforest.auto.core

import android.graphics.Path
import android.graphics.Rect
import com.antforest.auto.AutoService
import kotlinx.coroutines.delay
import kotlin.random.Random

/**
 * 拟人化手势与节拍引擎：
 * - 点击叠加小幅高斯随机偏移 + 随机按压时长
 * - 滑动采用带微弱曲率的二次贝塞尔曲线
 */
object Human {

    suspend fun sleep(minMs: Long, maxMs: Long) {
        val ms = if (maxMs <= minMs) minMs else Random.nextLong(minMs, maxMs + 1)
        delay(ms)
    }

    suspend fun tap(svc: AutoService, x: Float, y: Float, jitterPx: Float = 9f): Boolean {
        val (tx, ty) = HumanMath.clampPointTap(
            x = x,
            y = y,
            dx = HumanMath.gaussian(jitterPx * 0.6f),
            dy = HumanMath.gaussian(jitterPx * 0.6f),
            jitterPx = jitterPx
        )
        val dur = Random.nextLong(45L, 98L)
        return svc.tap(tx, ty, dur)
    }

    suspend fun tapRect(svc: AutoService, r: Rect): Boolean {
        val jx = (r.width() * 0.18f).coerceIn(4f, 18f)
        val jy = (r.height() * 0.18f).coerceIn(4f, 14f)
        val (tx, ty) = HumanMath.clampRectTap(
            left = r.left,
            top = r.top,
            right = r.right,
            bottom = r.bottom,
            rawOffsetX = HumanMath.gaussian(jx * 0.5f),
            rawOffsetY = HumanMath.gaussian(jy * 0.5f)
        )
        val dur = Random.nextLong(48L, 102L)
        return svc.tap(tx, ty, dur)
    }

    /** 贝塞尔曲线滑动（模拟真人略带弧度的拇指滑动）。 */
    suspend fun swipe(
        svc: AutoService,
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        minDurMs: Long = 340L,
        maxDurMs: Long = 560L
    ): Boolean {
        val sx = x1 + HumanMath.gaussian(10f).coerceIn(-18f, 18f)
        val sy = y1 + HumanMath.gaussian(10f).coerceIn(-18f, 18f)
        val ex = x2 + HumanMath.gaussian(10f).coerceIn(-18f, 18f)
        val ey = y2 + HumanMath.gaussian(10f).coerceIn(-18f, 18f)
        val cx = (sx + ex) / 2f + Random.nextFloat() * 70f - 35f
        val cy = (sy + ey) / 2f + Random.nextFloat() * 50f - 25f
        val path = Path().apply {
            moveTo(sx, sy)
            quadTo(cx, cy, ex, ey)
        }
        return svc.dispatchPath(path, Random.nextLong(minDurMs, maxDurMs + 1))
    }
}
