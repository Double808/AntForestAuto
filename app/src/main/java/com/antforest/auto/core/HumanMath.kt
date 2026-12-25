package com.antforest.auto.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * 拟人化手势几何纯算法（与 Android SDK 解耦，便于单元测试边界裁剪与随机分布）。
 */
internal object HumanMath {

    fun gaussian(sigma: Float, random: Random = Random): Float {
        val u1 = random.nextDouble().coerceAtLeast(1e-6)
        val u2 = random.nextDouble()
        return (sqrt(-2.0 * ln(u1)) * cos(2.0 * PI * u2) * sigma).toFloat()
    }

    fun clampPointTap(x: Float, y: Float, dx: Float, dy: Float, jitterPx: Float = 9f): Pair<Float, Float> {
        val tx = (x + dx.coerceIn(-jitterPx, jitterPx)).coerceAtLeast(1f)
        val ty = (y + dy.coerceIn(-jitterPx, jitterPx)).coerceAtLeast(1f)
        return tx to ty
    }

    /**
     * 在控件矩形内生成带边距保护的点击坐标，确保极窄或退化矩形也不会越界或抛出 coerceIn 异常。
     */
    fun clampRectTap(
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        rawOffsetX: Float,
        rawOffsetY: Float
    ): Pair<Float, Float> {
        val width = right - left
        val height = bottom - top
        val jx = (width * 0.18f).coerceIn(4f, 18f)
        val jy = (height * 0.18f).coerceIn(4f, 14f)
        val minX = if (width > 4) left + 2f else left.toFloat()
        val maxX = if (width > 4) right - 2f else right.toFloat().coerceAtLeast(minX)
        val minY = if (height > 4) top + 2f else top.toFloat()
        val maxY = if (height > 4) bottom - 2f else bottom.toFloat().coerceAtLeast(minY)
        val centerX = (left + right) * 0.5f
        val centerY = (top + bottom) * 0.5f
        val tx = (centerX + rawOffsetX.coerceIn(-jx, jx)).coerceIn(minX, maxX)
        val ty = (centerY + rawOffsetY.coerceIn(-jy, jy)).coerceIn(minY, maxY)
        return tx to ty
    }
}
