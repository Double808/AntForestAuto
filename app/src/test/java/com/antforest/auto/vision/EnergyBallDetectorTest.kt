package com.antforest.auto.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EnergyBallDetectorTest {

    private val w = 1080
    private val h = 2400
    // 亮翠绿能量球颜色 (R=140, G=238, B=56 -> H≈91°, S≈0.76, V≈0.93)
    private val ripeGreen = (0xFF shl 24) or (140 shl 16) or (238 shl 8) or 56
    // 半透明灰绿未成熟球 (低饱和度)
    private val paleUnripe = (0xFF shl 24) or (165 shl 16) or (190 shl 8) or 160
    private val skyBlue = (0xFF shl 24) or (190 shl 16) or (230 shl 8) or 250

    @Test
    fun pixelClassifierAcceptsRipeLimeAndRejectsPaleOrBlue() {
        assertTrue(EnergyBallDetector.isRipeGreenBallPixel(ripeGreen))
        assertFalse(EnergyBallDetector.isRipeGreenBallPixel(paleUnripe))
        assertFalse(EnergyBallDetector.isRipeGreenBallPixel(skyBlue))
    }

    @Test
    fun detectFusesHsvAndOcrWhileFilteringBadgesUnripeAndReviveBalls() {
        val roi = EnergyBallDetector.skyBallRoi(w, h)
        val canvas = Array(h) { IntArray(w) { skyBlue } }

        fun drawDisc(cx: Int, cy: Int, radius: Int, color: Int) {
            for (y in (cy - radius)..(cy + radius)) {
                if (y !in 0 until h) continue
                for (x in (cx - radius)..(cx + radius)) {
                    if (x !in 0 until w) continue
                    if ((x - cx) * (x - cx) + (y - cy) * (y - cy) <= radius * radius) {
                        canvas[y][x] = color
                    }
                }
            }
        }

        // 球 1: 正常成熟绿球 (400, 640)，配合 OCR "68g" 应融合为带克数标签的球
        drawDisc(400, 640, 58, ripeGreen)
        // 球 2: 未成熟倒计时绿球 (580, 640)，下方带 "还剩 15:20"，应被剔除
        drawDisc(580, 640, 58, ripeGreen)
        // 球 3: 复活能量绿球 (760, 640)，下方带 "复活能量"，应被剔除
        drawDisc(760, 640, 58, ripeGreen)
        // 伪球 4: 右上角 1t 徽章区 (910, 560 -> rx=0.84, ry=0.233)，应被 SkyRoiFilter 排除
        drawDisc(910, 560, 58, ripeGreen)

        val ocr = listOf(
            OcrTextBox("68g", BoxBounds(375, 625, 425, 655)),
            OcrTextBox("还剩 15:20", BoxBounds(530, 680, 630, 710)),
            OcrTextBox("复活能量", BoxBounds(720, 700, 800, 735)),
            // 球 5: HSV 未检出但 OCR 明确读到 "112g" 的成熟球 (240, 660)
            OcrTextBox("112g", BoxBounds(210, 645, 270, 675))
        )

        val balls = EnergyBallDetector.detect(
            screenWidth = w,
            screenHeight = h,
            ocrItems = ocr,
            readRoiRow = { py, buf ->
                System.arraycopy(canvas[py], roi.left, buf, 0, roi.width())
            }
        )

        // 预期仅保留 x=240 ("112g") 与 x≈400 ("68g")，按从左到右排序
        assertEquals(2, balls.size)
        assertEquals("112g", balls[0].label)
        assertEquals(240f, balls[0].x, 2f)
        assertEquals("68g", balls[1].label)
        assertEquals(400f, balls[1].x, 6f)
    }
}
