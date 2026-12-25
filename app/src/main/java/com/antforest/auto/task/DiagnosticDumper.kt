package com.antforest.auto.task

import android.content.Context
import android.graphics.Bitmap
import com.antforest.auto.AutoService
import com.antforest.auto.alipay.AlipayPage
import com.antforest.auto.alipay.ForestNavigator
import com.antforest.auto.core.AppLog
import com.antforest.auto.core.DeviceCtl
import kotlinx.coroutines.delay
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 现场诊断工具：保存截图 + 无障碍控件树到 `filesDir/dumps/`（自动轮转保留最近 20 个文件），
 * 以及提供 M1 全链路探针与唤醒探针。
 */
object DiagnosticDumper {
    internal const val MAX_DUMP_FILES = 20
    private val stamp: String get() = SimpleDateFormat("MMdd_HHmmss", Locale.CHINA).format(Date())

    suspend fun dumpCurrent(ctx: Context, tag: String) {
        val svc = AutoService.instance ?: run {
            AppLog.e("dump: 无障碍未连接")
            return
        }
        val dir = File(ctx.filesDir, "dumps").apply { mkdirs() }
        cleanupDumps(dir)
        val base = "${stamp}_$tag"
        val t = System.currentTimeMillis()
        val bmp = svc.screenshot()
        if (bmp != null) {
            File(dir, "$base.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            AppLog.i("dump: 截图 ${bmp.width}x${bmp.height} 耗时 ${System.currentTimeMillis() - t}ms → $base.png")
            bmp.recycle()
        }
        File(dir, "$base.tree.txt").writeText(svc.dumpTree(3000))
        AppLog.i("dump: 控件树 → $base.tree.txt")
    }

    internal fun cleanupDumps(dir: File, maxFiles: Int = MAX_DUMP_FILES) {
        val files = dir.listFiles()?.filter { it.isFile } ?: return
        if (files.size <= maxFiles) return
        files.sortedBy { it.lastModified() }
            .take(files.size - maxFiles)
            .forEach { runCatching { it.delete() } }
    }

    suspend fun runM1Probe(ctx: Context) {
        val svc = AutoService.instance ?: run {
            AppLog.e("无障碍服务未连接，终止")
            return
        }
        AppLog.i(
            "初始: 亮屏=${DeviceCtl.isInteractive(ctx)} 锁屏=${DeviceCtl.isKeyguardLocked(ctx)} " +
                "安全锁=${DeviceCtl.isDeviceSecure(ctx)}"
        )
        val wl = DeviceCtl.acquireScreen(ctx, 3 * 60_000L)
        try {
            delay(600)
            if (!DeviceCtl.ensureUnlocked(ctx, svc)) return
            DeviceCtl.waitNetwork(ctx, 15_000)
            val (_, texts) = ForestNavigator.openOwnForest(ctx, svc) { dumpCurrent(ctx, it) }
            val state = AlipayPage.classify(svc.activePackage(), texts)
            AppLog.i("最终页面: $state, 前 30 条文字: ${texts.take(30).joinToString(" | ")}")
            dumpCurrent(ctx, "m1_${state.name.lowercase()}")
            delay(800)
            svc.home()
            delay(600)
        } finally {
            if (wl.isHeld) wl.release()
            delay(300)
            AppLog.i("息屏: performGlobalAction(LOCK_SCREEN)=${AutoService.instance?.lockScreen()}")
        }
    }

    suspend fun runWakeOnly(ctx: Context) {
        val wl = DeviceCtl.acquireScreen(ctx, 60_000L)
        try {
            delay(600)
            DeviceCtl.ensureUnlocked(ctx, AutoService.instance)
            delay(3000)
        } finally {
            if (wl.isHeld) wl.release()
            AutoService.instance?.lockScreen()
        }
    }
}
