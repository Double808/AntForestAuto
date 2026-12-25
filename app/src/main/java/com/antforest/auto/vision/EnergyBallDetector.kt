package com.antforest.auto.vision

import com.antforest.auto.domain.countdown.OwnCountdown
import kotlin.math.abs
import kotlin.math.hypot

/**
 * 能量球双模检测纯算法（HSV 亮绿圆斑连通域 + OCR `\d+g` 融合去重 + 未成熟/复活能量剔除）。
 *
 * 完全不依赖 `android.graphics.Bitmap` / `Color.colorToHSV` / `Rect`，
 * 既保证真机 <4ms 的下采样扫描速度，又可在本地 JVM 单元测试中直接构造像素与 OCR 框测试。
 */
object EnergyBallDetector {

    private val ballGramRegex = Regex("^(\\d{1,4})\\s*[gG克]$")
    private val unripeTimeRegex = Regex("还剩|\\d{1,2}:\\d{2}")
    private val reviveLabelRegex = Regex("复活|激活|过期|帮TA")

    fun skyBallRoi(screenWidth: Int, screenHeight: Int): BoxBounds = BoxBounds(
        left = (screenWidth * 0.06f).toInt(),
        top = (screenHeight * 0.19f).toInt(),
        right = (screenWidth * 0.88f).toInt(),
        bottom = (screenHeight * 0.35f).toInt()
    )

    fun skyOcrRoi(screenWidth: Int, screenHeight: Int): BoxBounds {
        val base = skyBallRoi(screenWidth, screenHeight)
        return base.copy(bottom = (screenHeight * 0.40f).toInt())
    }

    /** ARGB_8888 / RGB_565 解包后的 0xAARRGGBB 像素转亮绿能量球判定（与 Color.colorToHSV 等价且零对象分配）。 */
    internal fun isRipeGreenBallPixel(argb: Int): Boolean {
        val r = ((argb ushr 16) and 0xFF) / 255f
        val g = ((argb ushr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        val max = maxOf(r, g, b)
        if (max < 0.72f) return false
        val min = minOf(r, g, b)
        val delta = max - min
        val saturation = if (max == 0f) 0f else delta / max
        if (saturation < 0.62f || delta == 0f) return false
        val rawHue = when (max) {
            r -> 60f * ((g - b) / delta)
            g -> 60f * (((b - r) / delta) + 2f)
            else -> 60f * (((r - g) / delta) + 4f)
        }
        val hue = if (rawHue < 0f) rawHue + 360f else rawHue
        return hue in 58f..110f
    }

    /**
     * @param readRoiRow 读取全屏 y=[py], x=[roi.left ..< roi.right] 的一行 ARGB 像素写入 [rowBuffer]
     */
    fun detect(
        screenWidth: Int,
        screenHeight: Int,
        ocrItems: List<OcrTextBox>,
        readRoiRow: (py: Int, rowBuffer: IntArray) -> Unit
    ): List<EnergyBall> {
        val roi = skyBallRoi(screenWidth, screenHeight)
        if (roi.width() < 8 || roi.height() < 8) return emptyList()

        val candidates = ArrayList<EnergyBall>()

        // 1) 快速下采样 4x HSV 绿球连通域扫描（仅 ~220x96 像素，耗时 <4ms）
        val step = 4
        val gw = roi.width() / step
        val gh = roi.height() / step
        val mask = BooleanArray(gw * gh)
        val rowPixels = IntArray(roi.width())

        for (gy in 0 until gh) {
            val py = roi.top + gy * step
            readRoiRow(py, rowPixels)
            for (gx in 0 until gw) {
                if (isRipeGreenBallPixel(rowPixels[gx * step])) {
                    mask[gy * gw + gx] = true
                }
            }
        }

        val visited = BooleanArray(gw * gh)
        val queue = IntArray(gw * gh)
        val dirs = intArrayOf(1, -1, gw, -gw)
        val minDia = (screenWidth * 0.055f).toInt()
        val maxDia = (screenWidth * 0.20f).toInt()

        for (i in mask.indices) {
            if (!mask[i] || visited[i]) continue
            var head = 0
            var tail = 0
            queue[tail++] = i
            visited[i] = true
            var minX = gw
            var maxX = 0
            var minY = gh
            var maxY = 0
            var count = 0

            while (head < tail) {
                val cur = queue[head++]
                val cx = cur % gw
                val cy = cur / gw
                if (cx < minX) minX = cx
                if (cx > maxX) maxX = cx
                if (cy < minY) minY = cy
                if (cy > maxY) maxY = cy
                count++
                for (d in dirs) {
                    val nxt = cur + d
                    if (nxt !in mask.indices || visited[nxt] || !mask[nxt]) continue
                    val nx = nxt % gw
                    if (abs(nx - cx) > 1) continue
                    visited[nxt] = true
                    queue[tail++] = nxt
                }
            }

            val bw = (maxX - minX + 1) * step
            val bh = (maxY - minY + 1) * step
            val aspect = bw.toFloat() / bh.coerceAtLeast(1)
            if (bw in minDia..maxDia && bh in minDia..maxDia && aspect in 0.65f..1.45f && count >= 140) {
                val cx = roi.left + (minX + maxX) * 0.5f * step
                val cy = roi.top + (minY + maxY) * 0.5f * step
                if (!SkyRoiFilter.isExcludedBadge(cx, cy, screenWidth, screenHeight)) {
                    candidates += EnergyBall(cx, cy, (bw + bh) * 0.25f, "hsv")
                }
            }
        }

        // 2) 叠加 OCR 扫描：剔除未成熟倒计时球与好友复活能量球，同时补漏带 "\d+g" 的球
        val unripeCenters = ocrItems
            .filter { unripeTimeRegex.containsMatchIn(it.text) || OwnCountdown.duration(it.text) != null }
            .map { it.bounds.exactCenterX() to it.bounds.exactCenterY() }
        val reviveCenters = ocrItems
            .filter { reviveLabelRegex.containsMatchIn(it.text) }
            .map { it.bounds.exactCenterX() to it.bounds.exactCenterY() }

        fun isNearRevive(x: Float, y: Float): Boolean =
            reviveCenters.any { (rx, ry) ->
                abs(x - rx) < screenWidth * 0.085f &&
                    (ry - y) in (-screenWidth * 0.08f)..(screenWidth * 0.14f)
            }

        candidates.removeAll { b ->
            unripeCenters.any { (ux, uy) -> hypot(b.x - ux, b.y - uy) < screenWidth * 0.11f } ||
                isNearRevive(b.x, b.y)
        }

        for (item in ocrItems) {
            val clean = item.text.replace(" ", "")
            if (!ballGramRegex.matches(clean)) continue
            val cx = item.bounds.exactCenterX()
            val cy = item.bounds.exactCenterY()
            if (cy > roi.bottom) continue
            if (SkyRoiFilter.isExcludedBadge(cx, cy, screenWidth, screenHeight)) continue
            if (unripeCenters.any { (ux, uy) -> hypot(cx - ux, cy - uy) < screenWidth * 0.11f }) continue
            if (isNearRevive(cx, cy)) continue
            val existingIdx = candidates.indexOfFirst { hypot(it.x - cx, it.y - cy) < screenWidth * 0.09f }
            if (existingIdx >= 0) {
                candidates[existingIdx] = candidates[existingIdx].copy(label = clean)
            } else {
                candidates += EnergyBall(cx, cy, screenWidth * 0.055f, clean)
            }
        }

        return candidates.sortedBy { it.x }
    }
}
