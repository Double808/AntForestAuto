package com.antforest.auto

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.antforest.auto.core.AppLog
import com.antforest.auto.core.DeviceCtl
import com.antforest.auto.schedule.Scheduler
import com.antforest.auto.task.TaskRunner
import com.antforest.auto.task.TaskType
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 开发调试入口（仅 adb shell 可调用，受 DUMP 权限保护）：
 *   am broadcast -a com.antforest.auto.DEBUG -p com.antforest.auto --es cmd run --es task m1_probe
 *   am broadcast ... --es cmd schedule --ei sec 60 --es task m1_probe   (预约后立即息屏)
 *   am broadcast ... --es cmd dump --ei delay 3
 *   am broadcast ... --es cmd lock
 *   am broadcast ... --es cmd status
 */
class DebugReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val app = ctx.applicationContext
        val cmd = intent.getStringExtra("cmd") ?: "status"
        AppLog.i("DebugReceiver: cmd=$cmd")
        when (cmd) {
            "run" -> TaskRunner.launch(app, intent.getStringExtra("task") ?: TaskType.M1_PROBE.id, "adb")
            "schedule" -> {
                val sec = intent.getIntExtra("sec", 60)
                val task = intent.getStringExtra("task") ?: TaskType.M1_PROBE.id
                Scheduler.scheduleOnce(app, System.currentTimeMillis() + sec * 1000L, task)
                App.scope.launch {
                    delay(1500)
                    AppLog.i("schedule: 预约完成，执行息屏 ok=${AutoService.instance?.lockScreen()}")
                }
            }
            "dump" -> App.scope.launch {
                delay(intent.getIntExtra("delay", 0) * 1000L)
                TaskRunner.dumpCurrent(app, "adb")
            }
            "lock" -> AppLog.i("lock ok=${AutoService.instance?.lockScreen()}")
            "keepalive" -> KeepAliveService.start(app)
            "ai_test" -> App.scope.launch {
                val res = com.antforest.auto.ai.AiVisionClient.testConnection(
                    app,
                    com.antforest.auto.data.Config.aiBaseUrl(app),
                    com.antforest.auto.data.Config.aiModel(app),
                    null
                )
                AppLog.i("ai_test: ${res.getOrElse { "失败: ${it.message}" }}")
            }
            else -> AppLog.i(
                "status: a11y=${AutoService.instance != null} 亮屏=${DeviceCtl.isInteractive(app)} " +
                    "锁屏=${DeviceCtl.isKeyguardLocked(app)} 安全锁=${DeviceCtl.isDeviceSecure(app)} " +
                    "忽略电池优化=${DeviceCtl.isIgnoringBatteryOpt(app)}"
            )
        }
    }
}
