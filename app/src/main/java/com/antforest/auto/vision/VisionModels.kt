package com.antforest.auto.vision

import android.graphics.PointF
import android.graphics.Rect

/**
 * 纯 Kotlin 矩形与文本块模型：
 * 隔离 `android.graphics.Rect`（在无 Robolectric 的本地 JVM 单测中为空桩），
 * 使视觉空间过滤、双行倒计时配对、排行榜姓名关联与 HSV 能量球检测均可在毫秒级 JVM 单测中直接验证。
 */
data class BoxBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    fun width(): Int = right - left
    fun height(): Int = bottom - top
    fun exactCenterX(): Float = (left + right) * 0.5f
    fun exactCenterY(): Float = (top + bottom) * 0.5f
}

data class OcrTextBox(val text: String, val bounds: BoxBounds)

data class OcrItem(val text: String, val bounds: Rect) {
    fun toTextBox(): OcrTextBox = OcrTextBox(
        text = text,
        bounds = BoxBounds(bounds.left, bounds.top, bounds.right, bounds.bottom)
    )
}

/**
 * 精确子串框定位：当 ML Kit 将同一行多个图标文字合并为一个 Line（例如「乐园 背包 领奖励」），
 * 优先按符号/词元列表拼接并集框，兜底按字符位置比例切分，避免点偏到左侧相邻图标。
 */
object OcrSubBoxLocator {
    fun locateKeyword(
        lineText: String,
        lineBounds: BoxBounds,
        parts: List<OcrTextBox>,
        keyword: String
    ): BoxBounds? {
        if (keyword.isEmpty() || !lineText.contains(keyword)) return null
        val trimmed = lineText.trim()
        if (trimmed == keyword) return lineBounds

        val target = keyword.filterNot(Char::isWhitespace)
        if (parts.isNotEmpty() && target.isNotEmpty()) {
            for (start in parts.indices) {
                val sb = StringBuilder()
                var left = Int.MAX_VALUE
                var top = Int.MAX_VALUE
                var right = Int.MIN_VALUE
                var bottom = Int.MIN_VALUE
                for (end in start until parts.size) {
                    val piece = parts[end].text.filterNot(Char::isWhitespace)
                    if (piece.isEmpty()) continue
                    sb.append(piece)
                    val b = parts[end].bounds
                    if (b.left < left) left = b.left
                    if (b.top < top) top = b.top
                    if (b.right > right) right = b.right
                    if (b.bottom > bottom) bottom = b.bottom
                    val current = sb.toString()
                    if (current == target) {
                        return BoxBounds(left, top, right, bottom)
                    }
                    if (!target.startsWith(current)) break
                }
            }
        }

        // 兜底：按字符索引占整行长度的比例切分水平范围
        val idx = lineText.indexOf(keyword)
        val totalLen = lineText.length.coerceAtLeast(1)
        val width = lineBounds.width().coerceAtLeast(1)
        val subLeft = lineBounds.left + (width * idx) / totalLen
        val subRight = lineBounds.left + (width * (idx + keyword.length)) / totalLen
        return BoxBounds(
            left = subLeft.coerceIn(lineBounds.left, lineBounds.right),
            top = lineBounds.top,
            right = subRight.coerceIn(subLeft + 1, lineBounds.right.coerceAtLeast(subLeft + 1)),
            bottom = lineBounds.bottom
        )
    }
}

data class EnergyBall(val x: Float, val y: Float, val radius: Float, val label: String = "")

/**
 * 蚂蚁森林天空区域排除规则（自己森林倒计时扫描与能量球检测共用）：
 * 过滤右上角 "1t / 96次 / 还剩xx天" 徽章、左上角个人信息卡片及左上角日常挑战/活力值图标。
 */
object SkyRoiFilter {
    fun isExcludedBadge(x: Float, y: Float, screenWidth: Int, screenHeight: Int): Boolean {
        if (screenWidth <= 0 || screenHeight <= 0) return true
        val rx = x / screenWidth
        val ry = y / screenHeight
        if (rx > 0.80f && ry < 0.28f) return true   // 右上角 1t 徽章
        if (rx < 0.45f && ry < 0.19f) return true   // 左上角个人信息卡片
        if (rx < 0.30f && ry < 0.235f) return true  // 左上角活动/限时挑战气泡 (实测 262~264, 508~516)
        return false
    }
}

fun pt(w: Int, h: Int, rx: Float, ry: Float): PointF = PointF(w * rx, h * ry)
