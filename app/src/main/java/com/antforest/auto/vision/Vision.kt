package com.antforest.auto.vision

import android.graphics.Bitmap
import android.graphics.PointF
import android.graphics.Rect
import com.antforest.auto.core.AppLog
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import kotlinx.coroutines.tasks.await

/**
 * Android 视觉引擎适配器：
 * 1) Google ML Kit 离线中文 OCR（识别 Canvas 按钮、能量球克数、好友倒计时、弹窗文案）
 * 2) 桥接 Bitmap 到纯算法 [EnergyBallDetector] 完成双模能量球检测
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

    suspend fun findEnergyBalls(bitmap: Bitmap): List<EnergyBall> {
        val w = bitmap.width
        val h = bitmap.height
        val ballRoi = EnergyBallDetector.skyBallRoi(w, h)
        val ocrRoiBox = EnergyBallDetector.skyOcrRoi(w, h)
        val ocrItems = ocr(bitmap, Rect(ocrRoiBox.left, ocrRoiBox.top, ocrRoiBox.right, ocrRoiBox.bottom))
        return EnergyBallDetector.detect(
            screenWidth = w,
            screenHeight = h,
            ocrItems = ocrItems.map { it.toTextBox() },
            readRoiRow = { py, rowBuffer ->
                bitmap.getPixels(rowBuffer, 0, ballRoi.width(), ballRoi.left, py, ballRoi.width(), 1)
            }
        )
    }

    /** 比例坐标转绝对像素（以 1080x2400 实测为基准）。 */
    fun pt(w: Int, h: Int, rx: Float, ry: Float): PointF = PointF(w * rx, h * ry)
}
