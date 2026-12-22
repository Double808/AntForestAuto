package com.antforest.auto

import android.graphics.Path
import android.graphics.Rect
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * 拟人化手势与节拍引擎：
 * - 点击叠加小幅高斯随机偏移 + 随机按压时长
 * - 滑动采用带微弱曲率的二次贝塞尔曲线
 */
object Human {

    private fun gaussian(sigma: Float): Float {
        val u1 = Random.nextDouble().coerceAtLeast(1e-6)
        val u2 = Random.nextDouble()
        return (sqrt(-2.0 * ln(u1)) * cos(2.0 * PI * u2) * sigma).toFloat()
    }

    suspend fun sleep(minMs: Long, maxMs: Long) {
        val ms = if (maxMs <= minMs) minMs else Random.nextLong(minMs, maxMs + 1)
        delay(ms)
    }

    suspend fun tap(svc: AutoService, x: Float, y: Float, jitterPx: Float = 9f): Boolean {
        val tx = (x + gaussian(jitterPx * 0.6f).coerceIn(-jitterPx, jitterPx)).coerceAtLeast(1f)
        val ty = (y + gaussian(jitterPx * 0.6f).coerceIn(-jitterPx, jitterPx)).coerceAtLeast(1f)
        val dur = Random.nextLong(45L, 98L)
        return svc.tap(tx, ty, dur)
    }

    suspend fun tapRect(svc: AutoService, r: Rect): Boolean {
        val jx = (r.width() * 0.18f).coerceIn(4f, 18f)
        val jy = (r.height() * 0.18f).coerceIn(4f, 14f)
        val minX = if (r.width() > 4) r.left + 2f else r.left.toFloat()
        val maxX = if (r.width() > 4) r.right - 2f else r.right.toFloat().coerceAtLeast(minX)
        val minY = if (r.height() > 4) r.top + 2f else r.top.toFloat()
        val maxY = if (r.height() > 4) r.bottom - 2f else r.bottom.toFloat().coerceAtLeast(minY)
        val tx = (r.exactCenterX() + gaussian(jx * 0.5f).coerceIn(-jx, jx)).coerceIn(minX, maxX)
        val ty = (r.exactCenterY() + gaussian(jy * 0.5f).coerceIn(-jy, jy)).coerceIn(minY, maxY)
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
        val sx = x1 + gaussian(10f).coerceIn(-18f, 18f)
        val sy = y1 + gaussian(10f).coerceIn(-18f, 18f)
        val ex = x2 + gaussian(10f).coerceIn(-18f, 18f)
        val ey = y2 + gaussian(10f).coerceIn(-18f, 18f)
        val cx = (sx + ex) / 2f + Random.nextFloat() * 70f - 35f
        val cy = (sy + ey) / 2f + Random.nextFloat() * 50f - 25f
        val path = Path().apply {
            moveTo(sx, sy)
            quadTo(cx, cy, ex, ey)
        }
        return svc.dispatchPath(path, Random.nextLong(minDurMs, maxDurMs + 1))
    }
}
