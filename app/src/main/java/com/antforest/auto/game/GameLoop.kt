package com.antforest.auto.game

import android.content.Context
import android.os.SystemClock
import androidx.core.graphics.scale
import com.antforest.auto.AutoService
import com.antforest.auto.alipay.AlipayPage
import com.antforest.auto.core.AppLog
import com.antforest.auto.vision.FastCapture
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay

/** 识别持续处理最新帧，仅允许一个在途手势。手势完成后重新选点，不补发过时坐标。 */
object GameLoop {
    private fun now(): Long = SystemClock.elapsedRealtime()

    suspend fun play(ctx: Context, svc: AutoService, rain: Boolean, seconds: Int): Boolean = coroutineScope {
        val dm = ctx.resources.displayMetrics
        val width = dm.widthPixels
        val height = dm.heightPixels
        val w = if (FastCapture.isReady) FastCapture.capWidth else width / 2
        val h = if (FastCapture.isReady) FastCapture.capHeight else height / 2
        val pixels = IntArray(w * h)
        val vision = GameVision(w, h)
        val aim = GameAim(rain)
        val label = if (rain) "能量雨" else "打地鼠"
        val start = now()
        var deadline = start + if (rain) 16_800L else seconds * 1000L + 3400L
        var lastFrame = start
        var lastActive = start
        var lastCheck = start - 200
        var firstTarget = 0L
        var frames = 0
        var snapshots = 0
        var peak = 0
        var success = 0
        var failed = 0
        var pending: Deferred<Boolean>? = null
        var interrupted = false
        while (now() < deadline) {
            val gesture = pending
            if (gesture != null && gesture.isCompleted) {
                if (gesture.await()) success++ else failed++
                pending = null
            }
            val before = now()
            if (before - lastCheck >= 150) {
                if (svc.activePackage() != AlipayPage.PKG) {
                    interrupted = true
                    break
                }
                lastCheck = before
            }
            val fast = FastCapture.readPixels(pixels)
            if (!fast) {
                if (FastCapture.isReady && before - lastFrame < 350) {
                    delay(6)
                    continue
                }
                // 录屏被其他应用中断时，按无障碍截屏限频重新确认画面，禁止盲扫。
                if (!snapshot(svc, pixels, w, h)) {
                    interrupted = true
                    break
                }
                snapshots++
            }
            lastFrame = now()
            frames++
            val scene = if (rain) vision.rain(pixels, w, lastFrame, !fast) else vision.mole(pixels, w)
            aim.update(scene, lastFrame)
            if (!scene.active) {
                if (lastFrame - lastActive > if (firstTarget == 0L) 4500L else 240L) break
                delay(12)
                continue
            }
            lastActive = lastFrame
            peak = maxOf(peak, scene.targets.size)
            if (firstTarget == 0L && scene.targets.isNotEmpty()) {
                firstTarget = lastFrame
                // 开场 3、2、1 动画不计入有效时间。
                if (!rain) deadline = minOf(deadline, firstTarget + seconds * 1000L)
            }
            if (pending == null && scene.targets.isNotEmpty()) {
                if (svc.activePackage() != AlipayPage.PKG) {
                    interrupted = true
                    break
                }
                val t = now()
                val target = aim.choose(scene, t, t - lastFrame)
                if (target != null && t < deadline) {
                    aim.sent(target, t)
                    pending = async(start = CoroutineStart.UNDISPATCHED) {
                        svc.tap(target.x * width, target.y * height, durationMs = 30L)
                    }
                }
            }
            delay(8)
        }
        pending?.let { if (it.await()) success++ else failed++ }
        AppLog.i(
            "$label: 帧数=$frames 慢速截图=$snapshots 同屏峰值=$peak 手势完成=$success 失败=$failed " +
                "耗时=${now() - start}ms 中断=$interrupted"
        )
        !interrupted && success > 0 && svc.activePackage() == AlipayPage.PKG
    }

    private suspend fun snapshot(svc: AutoService, dest: IntArray, w: Int, h: Int): Boolean {
        val source = svc.screenshot() ?: return false
        try {
            val small = source.scale(w, h, filter = false)
            try {
                small.getPixels(dest, 0, w, 0, 0, w, h)
                // Bitmap ARGB -> 与 ImageReader 相同的低字节红色布局。
                for (i in dest.indices) dest[i] = Integer.reverseBytes(dest[i]) ushr 8
            } finally {
                if (small !== source) small.recycle()
            }
        } finally {
            source.recycle()
        }
        return true
    }
}
