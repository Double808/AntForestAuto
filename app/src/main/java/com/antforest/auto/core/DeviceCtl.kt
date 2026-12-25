package com.antforest.auto.core

import android.app.KeyguardManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.PowerManager
import com.antforest.auto.AutoService
import com.antforest.auto.WakeActivity
import kotlinx.coroutines.delay

/** 设备控制：亮屏、锁屏状态、解锁、网络就绪。 */
object DeviceCtl {

    fun pm(ctx: Context): PowerManager = ctx.getSystemService(PowerManager::class.java)!!
    fun km(ctx: Context): KeyguardManager = ctx.getSystemService(KeyguardManager::class.java)!!

    fun isInteractive(ctx: Context): Boolean = pm(ctx).isInteractive
    fun isKeyguardLocked(ctx: Context): Boolean = km(ctx).isKeyguardLocked
    fun isDeviceSecure(ctx: Context): Boolean = km(ctx).isDeviceSecure
    fun isIgnoringBatteryOpt(ctx: Context): Boolean = pm(ctx).isIgnoringBatteryOptimizations(ctx.packageName)

    /** 亮屏并在任务期间保持常亮（超时自动释放兜底）。 */
    @Suppress("DEPRECATION")
    fun acquireScreen(ctx: Context, timeoutMs: Long): PowerManager.WakeLock =
        pm(ctx).newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
            "AntForest:screen"
        ).apply {
            setReferenceCounted(false)
            acquire(timeoutMs)
        }

    /**
     * 确保已解锁：
     * 1) 未锁 → 直接返回
     * 2) 拉起 WakeActivity → requestDismissKeyguard（无密码时系统直接撤掉锁屏）
     * 3) 仍锁 → 无障碍上滑兜底
     */
    suspend fun ensureUnlocked(ctx: Context, svc: AutoService?): Boolean {
        if (!isKeyguardLocked(ctx)) {
            AppLog.i("解锁: 当前未锁屏")
            return true
        }
        if (isDeviceSecure(ctx)) {
            AppLog.w("解锁: 设备设置了安全锁屏(密码/图案/PIN)，无法自动解锁，请移除锁屏密码")
        }
        WakeActivity.result.value = null
        ctx.startActivity(WakeActivity.intent(ctx))
        repeat(30) {
            delay(200)
            if (!isKeyguardLocked(ctx)) {
                AppLog.i("解锁: requestDismissKeyguard 成功 (${WakeActivity.result.value ?: "-"})")
                return true
            }
        }
        AppLog.w("解锁: dismiss 后仍锁定 (${WakeActivity.result.value})，尝试上滑兜底")
        if (svc != null) {
            val dm = ctx.resources.displayMetrics
            val x = dm.widthPixels / 2f
            svc.swipe(x, dm.heightPixels * 0.92f, x, dm.heightPixels * 0.30f, 320)
            repeat(15) {
                delay(200)
                if (!isKeyguardLocked(ctx)) {
                    AppLog.i("解锁: 上滑成功")
                    return true
                }
            }
        }
        AppLog.e("解锁: 失败，仍处于锁屏")
        return false
    }

    suspend fun waitNetwork(ctx: Context, timeoutMs: Long): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)!!
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < timeoutMs) {
            val caps = cm.getNetworkCapabilities(cm.activeNetwork)
            if (caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                AppLog.i("网络就绪 (${System.currentTimeMillis() - start}ms)")
                return true
            }
            delay(500)
        }
        AppLog.w("网络等待超时 ${timeoutMs}ms")
        return false
    }
}
