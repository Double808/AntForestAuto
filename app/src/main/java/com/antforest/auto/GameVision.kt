package com.antforest.auto

import kotlin.math.abs
import kotlin.math.max

/** 归一化屏幕坐标，速度单位为屏高/毫秒。 */
internal data class GameTarget(val id: Int, val x: Float, val y: Float, val vy: Float = 0f)
internal data class GameScene(val active: Boolean, val targets: List<GameTarget> = emptyList())

/** ImageReader 的 RGBA 字节按小端读取，最低字节为红色。 */
internal class GameVision(val w: Int, val h: Int) {
    private val step = max(2, w / 160)
    private val cols = w / step
    private val rows = h / step
    private val mask = BooleanArray(cols * rows)
    private val queue = IntArray(mask.size)
    private var serial = 0
    private class Track(var target: GameTarget, var time: Long, var moving: Boolean = false)
    private val tracks = ArrayList<Track>()

    private fun green(p: Int): Boolean {
        val r = p and 255
        val g = p ushr 8 and 255
        val b = p ushr 16 and 255
        return g >= 182 && r >= 105 && g >= r + 12 && b < 112 && r > b + 57
    }

    // 只接受游戏中的蓝天。结算面板、森林首页和失效的黑帧都不能触发点击。
    private fun sky(pixels: IntArray, stride: Int): Boolean {
        var blue = 0
        for (y in 22..48 step 5) for (x in 5..95 step 10) {
            val p = pixels[y * h / 100 * stride + x * w / 100]
            val b = p ushr 16 and 255
            if (b > 205 && b > (p and 255) + 45 && (p ushr 8 and 255) > 135) blue++
        }
        return blue >= 25
    }

    fun rain(pixels: IntArray, stride: Int, now: Long, snapshot: Boolean = false): GameScene {
        if (!sky(pixels, stride)) {
            tracks.clear()
            return GameScene(false)
        }
        tracks.removeAll { now - it.time > 135 }
        // 下采样后只扫描一次。边缘保留空列，防止相邻行首尾连通。
        val first = rows * 7 / 100
        val end = rows * 94 / 100
        for (y in first until end) {
            val offset = y * step * stride
            for (x in 1 until cols - 1) mask[y * cols + x] = green(pixels[offset + x * step])
        }
        val found = ArrayList<GameTarget>()
        for (i in first * cols until end * cols) {
            if (!mask[i]) continue
            var head = 0
            var tail = 1
            queue[0] = i
            mask[i] = false
            var left = cols
            var right = 0
            var top = rows
            var bottom = 0
            while (head < tail) {
                val j = queue[head++]
                val x = j % cols
                val y = j / cols
                left = minOf(left, x)
                right = maxOf(right, x)
                top = minOf(top, y)
                bottom = maxOf(bottom, y)
                for (k in 0..3) {
                    val n = when (k) {
                        0 -> j - 1
                        1 -> j + 1
                        2 -> j - cols
                        else -> j + cols
                    }
                    if (mask[n]) {
                        mask[n] = false
                        queue[tail++] = n
                    }
                }
            }
            val width = right - left + 1
            val height = bottom - top + 1
            if (width !in cols * 8 / 100..cols * 17 / 100 ||
                height !in cols * 8 / 100..cols * 18 / 100 ||
                tail * 4 < width * height) continue
            val x = (left + right) * step * 0.5f / w
            val y = (top + bottom) * step * 0.5f / h
            if (x !in 0.07f..0.93f || y !in 0.10f..0.90f) continue
            // 自上而下处理，以速度预测位置关联同列相邻球。每条轨迹每帧只匹配一次。
            var match: Track? = null
            var distance = 0.044f
            for (track in tracks) {
                val dt = now - track.time
                val prev = track.target
                if (dt <= 0 || abs(prev.x - x) > 0.04f || y < prev.y - 0.005f) continue
                val score = abs(prev.y + prev.vy * dt - y) + abs(prev.x - x)
                if (score < distance) {
                    distance = score
                    match = track
                }
            }
            if (match == null) {
                val t = GameTarget(++serial, x, y, 0.00038f)
                tracks.add(Track(t, now))
                if (snapshot) found.add(t)
            } else {
                val prev = match.target
                val dy = y - prev.y
                val measured = (dy / (now - match.time)).coerceIn(0f, 0.0012f)
                val speed = if (dy > 0.002f) prev.vy * 0.65f + measured * 0.35f else prev.vy
                match.target = GameTarget(prev.id, x, y, speed)
                match.time = now
                if (dy > 0.002f) match.moving = true
                if (match.moving) found.add(match.target)
            }
        }
        return GameScene(true, found.sortedByDescending { it.y })
    }

    fun mole(pixels: IntArray, stride: Int): GameScene {
        // 木牌左右边缘 + 草垛，排除引导遮罩、结算和返回首页后的动画。
        var wood = 0
        for (y in 365..445 step 10) for (x in 29..71 step 6) {
            val p = pixels[y * h / 1000 * stride + x * w / 100]
            val r = p and 255
            val g = p ushr 8 and 255
            if (r > 160 && g in 96..214 && r > g + 22 && g > (p ushr 16 and 255) + 24) wood++
        }
        if (wood < 24) return GameScene(false)
        var straw = 0
        val found = ArrayList<GameTarget>(9)
        for (cell in 0..8) {
            val x = (0.2f + cell % 3 * 0.3f)
            val cx = (x * w).toInt()
            val base = (0.595f + cell / 3 * 0.102f) * h
            val p = pixels[base.toInt() * stride + cx]
            if ((p and 255) > 170 && (p ushr 8 and 255) > 95 && (p and 255) > (p ushr 16 and 255) + 45) straw++
            // 绿色小徽标随头像一起向上移动。以徽标中心下方约 0.07 屏宽定位头像。
            val radius = w / 40
            val start = (base - h * 0.126f).toInt().coerceAtLeast(0)
            val end = (base - h * 0.025f).toInt()
            var count = 0
            var sumY = 0
            var minY = h
            var maxY = 0
            for (y in start..end step 2) {
                // 下一排的徽标可能与上一排昵称条相邻，不能把两个色块合并。
                if (count > 0 && y - maxY > radius / 2 + 2) {
                    if (count >= radius * radius / 8 && maxY - minY >= w / 65) break
                    count = 0
                    sumY = 0
                    minY = h
                }
                for (xx in cx - radius..cx + radius step 2) {
                    if (green(pixels[y * stride + xx])) {
                        count++
                        sumY += y
                        minY = minOf(y, minY)
                        maxY = maxOf(y, maxY)
                    }
                }
            }
            if (count < radius * radius / 8 || maxY - minY !in w / 65..w / 12) continue
            val hit = minOf(sumY.toFloat() / count + w * 0.07f, base - w * 0.041f)
            found.add(GameTarget(cell, x, hit / h))
        }
        return if (straw >= 4) GameScene(true, found) else GameScene(false)
    }
}
