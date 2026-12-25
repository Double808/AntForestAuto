package com.antforest.auto.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GameVisionTest {
    private val w = 540
    private val h = 1200
    private val stride = 552
    private val vision = GameVision(w, h)
    private val pixels = IntArray(stride * h)
    private val sky = 0xffc070
    private val lime = 0x05f8bc

    private fun disc(x: Int, y: Int, radius: Int, color: Int) {
        for (dy in -radius..radius) for (dx in -radius..radius) {
            if (dx * dx + dy * dy <= radius * radius) pixels[(y + dy) * stride + x + dx] = color
        }
    }

    @Test
    fun trackMovingBallsInSameLaneAndRejectStationaryGreen() {
        fun frame(dy: Int, now: Long): GameScene {
            pixels.fill(sky)
            disc(90, 200 + dy, 35, lime)
            disc(90, 290 + dy, 35, lime)
            disc(360, 880 + dy, 35, lime)
            disc(272, 580, 35, lime)
            return vision.rain(pixels, stride, now)
        }
        assertTrue(frame(0, 0).targets.isEmpty())
        val moving = frame(19, 40)
        assertEquals(3, moving.targets.size)
        assertEquals(3, moving.targets.map { it.id }.distinct().size)
        val next = frame(38, 80)
        assertEquals(moving.targets.map { it.id }, next.targets.map { it.id })
        val aim = GameAim(true)
        aim.update(next, 80)
        val first = aim.choose(next, 90, 10)!!
        assertTrue(first.y > 918f / h)
        aim.sent(first, 90)
        assertNotEquals(first.id, aim.choose(next, 130, 50)!!.id)
        assertNull(aim.choose(next, 190, 110))
        pixels.fill(0)
        assertFalse(vision.rain(pixels, stride, 200).active)
    }

    @Test
    fun markersAboveStrawGiveAvatarCentersEvenOnFirstFrame() {
        pixels.fill(0x41b542)
        for (y in 420..560) for (x in 125..415) pixels[y * stride + x] = 0x6495c9
        for (x in listOf(108, 270, 432)) for (y in listOf(714, 836, 959)) disc(x, y, 31, 0x62b9ed)
        assertTrue(vision.mole(pixels, stride).targets.isEmpty())
        disc(108, 596, 12, lime)
        disc(108, 718, 12, lime)
        disc(432, 841, 12, lime)
        val scene = vision.mole(pixels, stride)
        assertEquals(listOf(0, 3, 8), scene.targets.map { it.id })
        assertEquals(634f, scene.targets.first().y * h, 4f)
        assertEquals(879f, scene.targets.last().y * h, 4f)
        for (y in 420..560) pixels.fill(0, y * stride, (y + 1) * stride)
        assertFalse(vision.mole(pixels, stride).active)
    }

    @Test
    fun boundRetriesAndRearmAfterDisappearance() {
        val aim = GameAim(false)
        val scene = GameScene(true, listOf(GameTarget(4, 0.5f, 0.64f)))
        for (i in 0L..500L step 50) {
            aim.update(scene, i)
            val t = aim.choose(scene, i, 0)
            if (i == 0L || i == 250L) aim.sent(t!!, i) else assertNull(t)
        }
        aim.update(GameScene(true), 650)
        aim.update(scene, 700)
        assertNotNull(aim.choose(scene, 700, 0))
        assertNull(aim.choose(GameScene(false), 700, 0))
    }

    @Test
    fun countdownCanBeNoisyButMustBeLive() {
        assertEquals(6, GameLabels.moleSeconds(listOf("三剩余时间乡", "00:06", "G10000g")))
        assertNull(GameLabels.moleSeconds(listOf("剩余时间", "00:00")))
    }
}
