package com.antforest.auto

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import java.nio.ByteOrder
import kotlinx.coroutines.delay
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 高速截屏引擎（MediaProjection + ImageReader）：
 * - 用于能量雨、打地鼠的连续取帧。
 * - 自动按 1/2 分辨率（540x1200）采集，内存仅 ~2.5MB，避免触发澎湃 OS 内存回收
 * - 配合 ADB `appops set com.antforest.auto PROJECT_MEDIA allow` 静默免弹窗授权
 */
object FastCapture {
    @Volatile private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    @Volatile private var reader: ImageReader? = null
    private var thread: HandlerThread? = null

    var scale: Int = 2
        private set
    var capWidth: Int = 540
        private set
    var capHeight: Int = 1200
        private set

    internal var pendingAuth: CompletableDeferred<Boolean>? = null

    val isReady: Boolean get() = projection != null && reader != null

    /** 确保高速截屏已就绪；若尚未授权则通过透明页请求一次（PROJECT_MEDIA allow 时静默通过）。 */
    suspend fun ensureReady(ctx: Context, timeoutMs: Long = 5000L): Boolean {
        if (isReady) return true
        val def = CompletableDeferred<Boolean>()
        pendingAuth = def
        runCatching {
            ctx.startActivity(
                Intent(ctx, CapturePermActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            )
        }.onFailure {
            AppLog.w("FastCapture: 启动授权页失败: ${it.message}")
            pendingAuth = null
            return false
        }
        return withTimeoutOrNull(timeoutMs) { def.await() } ?: false
    }

    internal fun onAuthResult(ctx: Context, resultCode: Int, data: Intent?) {
        if (resultCode == Activity.RESULT_OK && data != null) {
            // Android 14/15 必须先将前台服务升级为 FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION 再调用 getMediaProjection
            KeepAliveService.upgradeForMediaProjection(ctx, resultCode, data)
        } else {
            AppLog.w("FastCapture: 截屏授权未通过 resultCode=$resultCode")
            pendingAuth?.complete(false)
            pendingAuth = null
        }
    }

    internal fun initInForegroundService(ctx: Context, resultCode: Int, data: Intent?) {
        val ok = if (data != null) {
            runCatching {
                val mgr = ctx.getSystemService(MediaProjectionManager::class.java)
                val mp = mgr.getMediaProjection(resultCode, data) ?: return@runCatching false
                setup(ctx, mp)
                true
            }.getOrElse {
                AppLog.e("FastCapture: 创建 MediaProjection 失败", it)
                false
            }
        } else false
        pendingAuth?.complete(ok)
        pendingAuth = null
    }

    private fun setup(ctx: Context, mp: MediaProjection) {
        release()
        val dm = ctx.resources.displayMetrics
        scale = 2
        capWidth = (dm.widthPixels / scale).coerceAtLeast(360)
        capHeight = (dm.heightPixels / scale).coerceAtLeast(640)

        val ht = HandlerThread("FastCapture").apply { start() }
        val handler = Handler(ht.looper)
        val ir = ImageReader.newInstance(capWidth, capHeight, PixelFormat.RGBA_8888, 2)

        mp.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                AppLog.w("FastCapture: MediaProjection 已停止")
                if (projection === mp) release()
            }
        }, handler)

        val vd = mp.createVirtualDisplay(
            "AntForestFastCap",
            capWidth, capHeight, dm.densityDpi / scale,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            ir.surface, null, handler
        )

        projection = mp
        reader = ir
        display = vd
        thread = ht
        AppLog.i("FastCapture: 已就绪 ${capWidth}x${capHeight} (scale=1/$scale)")
    }

    /** 在消耗游戏机会之前验证流确实可读，避免其他录屏接管后的黑帧。 */
    suspend fun verifyStream(): Boolean {
        if (!isReady) return false
        val pixels = IntArray(capWidth * capHeight)
        var good = 0
        repeat(16) {
            if (readPixels(pixels) && pixels.any { (it and 0xffffff) != 0 }) {
                if (++good >= 2) return true
            }
            delay(32)
        }
        return false
    }

    /** 每局只分配一次像素数组，直接复用 RGBA 缓冲，跳过行尾填充。 */
    fun readPixels(out: IntArray): Boolean {
        val img = runCatching { reader?.acquireLatestImage() }.getOrNull() ?: return false
        return try {
            val plane = img.planes[0]
            if (plane.pixelStride != 4 || img.width * img.height != out.size) return false
            val src = plane.buffer.order(ByteOrder.LITTLE_ENDIAN).asIntBuffer()
            if (plane.rowStride == img.width * 4) {
                src.get(out)
            } else {
                for (row in 0 until img.height) {
                    src.position(row * plane.rowStride / 4)
                    src.get(out, row * img.width, img.width)
                }
            }
            true
        } catch (_: IllegalStateException) {
            false
        } finally {
            img.close()
        }
    }

    fun release() {
        runCatching { display?.release() }
        runCatching { reader?.close() }
        runCatching { projection?.stop() }
        runCatching { thread?.quitSafely() }
        display = null
        reader = null
        projection = null
        thread = null
    }
}

/** 透明授权页：请求 MediaProjection 令牌（ADB 放行 PROJECT_MEDIA 后自动无感通过）。 */
class CapturePermActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mgr = getSystemService(MediaProjectionManager::class.java)
        @Suppress("DEPRECATION")
        startActivityForResult(mgr.createScreenCaptureIntent(), 1001)
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 1001) {
            FastCapture.onAuthResult(applicationContext, resultCode, data)
            finish()
        }
    }
}
