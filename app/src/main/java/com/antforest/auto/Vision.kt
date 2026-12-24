package com.antforest.auto

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PointF
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import kotlinx.coroutines.tasks.await
import kotlin.math.abs
import kotlin.math.hypot

data class OcrItem(val text: String, val bounds: Rect)
data class EnergyBall(val x: Float, val y: Float, val radius: Float, val label: String = "")

/**
 * 视觉引擎：
 * 1) Google ML Kit 离线中文 OCR（识别 Canvas 按钮、能量球克数、好友倒计时、弹窗文案）
 * 2) 高速 HSV 绿色连通域检测（<10ms 定位能量球，不依赖重型 OpenCV AAR）
 */
object Vision {

    private val recognizer by lazy {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }

    /** 对整图或指定区域执行离线中文 OCR，返回全屏坐标系下的文字块列表。 */
    suspend fun ocr(bitmap: Bitmap, crop: Rect? = null): List<OcrItem> {
        val ox = crop?.left ?: 0
        val oy = crop?.top ?: 0
        val target = if (crop != null) {
            val safe = Rect(
                crop.left.coerceIn(0, bitmap.width - 1),
                crop.top.coerceIn(0, bitmap.height - 1),
                crop.right.coerceIn(1, bitmap.width),
                crop.bottom.coerceIn(1, bitmap.height)
            )
            if (safe.width() < 8 || safe.height() < 8) return emptyList()
            Bitmap.createBitmap(bitmap, safe.left, safe.top, safe.width(), safe.height())
        } else bitmap

        return try {
            val res = recognizer.process(InputImage.fromBitmap(target, 0)).await()
            val out = ArrayList<OcrItem>()
            for (block in res.textBlocks) {
                for (line in block.lines) {
                    val b = line.boundingBox ?: continue
                    val t = line.text.trim()
                    if (t.isNotEmpty()) {
                        out += OcrItem(t, Rect(b.left + ox, b.top + oy, b.right + ox, b.bottom + oy))
                    }
                }
            }
            out
        } catch (t: Throwable) {
            AppLog.e("OCR 识别异常", t)
            emptyList()
        } finally {
            if (target !== bitmap) target.recycle()
        }
    }

    fun findOcr(items: List<OcrItem>, vararg keywords: String): OcrItem? =
        items.firstOrNull { item -> keywords.any { kw -> item.text.contains(kw) } }

    private val BALL_GRAM_REGEX = Regex("^(\\d{1,4})\\s*[gG克]$")
    private val UNRIPE_TIME_REGEX = Regex("还剩|\\d{1,2}:\\d{2}")
    private val REVIVE_LABEL_REGEX = Regex("复活|激活|过期|帮TA")

    /**
     * 能量球双模检测（HSV 亮绿圆斑 + OCR "\d+g" 融合去重）。
     * 基于红米 Note 12 Turbo (1080x2400) 实测截图严格限定天空区：x∈[0.06, 0.88], y∈[0.19, 0.35] (456~840px)，
     * 彻底避开右上角 "1t" 徽章 (y<0.28, x>0.80) 和右侧 1v1 PK 挑战牌 (y≈940~1070)，
     * 同时过滤掉「还剩 MM:SS」未成熟倒计时球。
     */
    suspend fun findEnergyBalls(bitmap: Bitmap): List<EnergyBall> {
        val w = bitmap.width
        val h = bitmap.height
        val roi = Rect(
            (w * 0.06f).toInt(),
            (h * 0.19f).toInt(),
            (w * 0.88f).toInt(),
            (h * 0.35f).toInt()
        )

        val candidates = ArrayList<EnergyBall>()

        // 1) 快速下采样 4x HSV 绿球连通域扫描（仅 ~220x96 像素，耗时 <4ms）
        val step = 4
        val gw = roi.width() / step
        val gh = roi.height() / step
        val mask = BooleanArray(gw * gh)
        val hsv = FloatArray(3)
        val rowPixels = IntArray(roi.width())

        for (gy in 0 until gh) {
            val py = roi.top + gy * step
            bitmap.getPixels(rowPixels, 0, roi.width(), roi.left, py, roi.width(), 1)
            for (gx in 0 until gw) {
                val px = rowPixels[gx * step]
                Color.colorToHSV(px, hsv)
                // 蚂蚁森林可收取亮绿色能量球：高饱和高亮度黄绿/翠绿（排除半透明灰绿未成熟球）
                if (hsv[0] in 58f..110f && hsv[1] >= 0.62f && hsv[2] >= 0.72f) {
                    mask[gy * gw + gx] = true
                }
            }
        }

        val visited = BooleanArray(gw * gh)
        val queue = IntArray(gw * gh)
        val dirs = intArrayOf(1, -1, gw, -gw)

        for (i in mask.indices) {
            if (!mask[i] || visited[i]) continue
            var head = 0
            var tail = 0
            queue[tail++] = i
            visited[i] = true
            var minX = gw; var maxX = 0; var minY = gh; var maxY = 0
            var count = 0

            while (head < tail) {
                val cur = queue[head++]
                val cx = cur % gw
                val cy = cur / gw
                if (cx < minX) minX = cx; if (cx > maxX) maxX = cx
                if (cy < minY) minY = cy; if (cy > maxY) maxY = cy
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
            // 能量球直径通常在屏幕宽度的 6%~18%（1080 宽下约 65~195px）
            val minDia = (w * 0.055f).toInt()
            val maxDia = (w * 0.20f).toInt()
            val aspect = bw.toFloat() / bh.coerceAtLeast(1)
            if (bw in minDia..maxDia && bh in minDia..maxDia && aspect in 0.65f..1.45f && count >= 140) {
                val cx = roi.left + (minX + maxX) * 0.5f * step
                val cy = roi.top + (minY + maxY) * 0.5f * step
                if (!isExcludedBadge(cx, cy, w, h)) {
                    candidates += EnergyBall(cx, cy, (bw + bh) * 0.25f, "hsv")
                }
            }
        }

        // 2) 叠加 OCR 扫描 ROI（底部略向下扩至 0.40 以捕获球下方「复活能量/还剩」标签）：
        //    剔除未成熟倒计时球与好友复活能量球，同时补漏带 "\d+g" 的球
        val ocrRoi = Rect(roi.left, roi.top, roi.right, (h * 0.40f).toInt())
        val ocrItems = ocr(bitmap, ocrRoi)
        val unripeCenters = ocrItems
            .filter { UNRIPE_TIME_REGEX.containsMatchIn(it.text) || OwnCountdown.duration(it.text) != null }
            .map { PointF(it.bounds.exactCenterX(), it.bounds.exactCenterY()) }
        val reviveCenters = ocrItems
            .filter { REVIVE_LABEL_REGEX.containsMatchIn(it.text) }
            .map { PointF(it.bounds.exactCenterX(), it.bounds.exactCenterY()) }

        fun isNearRevive(x: Float, y: Float): Boolean =
            reviveCenters.any { r -> abs(x - r.x) < w * 0.085f && (r.y - y) in (-w * 0.08f)..(w * 0.14f) }

        // 剔除与「还剩 MM:SS」或「复活/激活」标签重叠的球
        candidates.removeAll { b ->
            unripeCenters.any { u -> hypot(b.x - u.x, b.y - u.y) < w * 0.11f } || isNearRevive(b.x, b.y)
        }

        for (item in ocrItems) {
            val clean = item.text.replace(" ", "")
            if (BALL_GRAM_REGEX.matches(clean)) {
                val cx = item.bounds.exactCenterX()
                val cy = item.bounds.exactCenterY()
                if (cy > roi.bottom) continue
                if (isExcludedBadge(cx, cy, w, h)) continue
                if (unripeCenters.any { u -> hypot(cx - u.x, cy - u.y) < w * 0.11f }) continue
                if (isNearRevive(cx, cy)) continue
                val existingIdx = candidates.indexOfFirst { hypot(it.x - cx, it.y - cy) < w * 0.09f }
                if (existingIdx >= 0) {
                    candidates[existingIdx] = candidates[existingIdx].copy(label = clean)
                } else {
                    candidates += EnergyBall(cx, cy, w * 0.055f, clean)
                }
            }
        }

        // 按从左到右排序，稳定可预期
        return candidates.sortedBy { it.x }
    }

    /** 过滤右上角 "1t / 96次 / 还剩xx天" 徽章、左上角个人信息卡片及左上角日常挑战/活力值图标 (262,514)。 */
    private fun isExcludedBadge(x: Float, y: Float, w: Int, h: Int): Boolean {
        val rx = x / w
        val ry = y / h
        if (rx > 0.80f && ry < 0.28f) return true // 右上角 1t 徽章
        if (rx < 0.45f && ry < 0.19f) return true // 左上角个人信息卡片
        if (rx < 0.30f && ry < 0.235f) return true // 左上角活动/限时挑战气泡 (实测 262~264, 508~516)
        return false
    }

    /** 比例坐标转绝对像素（以 1080x2400 实测为基准）。 */
    fun pt(w: Int, h: Int, rx: Float, ry: Float) = PointF(w * rx, h * ry)
}
