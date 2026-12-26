package com.antforest.auto

import android.app.ActivityManager
import android.app.Application
import com.antforest.auto.core.AppLog
import com.antforest.auto.data.AiUsageStore
import com.antforest.auto.data.CountdownStore
import com.antforest.auto.data.DailyStateStore
import com.antforest.auto.schedule.Scheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class App : Application() {
    companion object {
        lateinit var instance: App
            private set
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        AppLog.init(this)
        CountdownStore.init(this)
        DailyStateStore.init(this)
        AiUsageStore.init(this)
        AppLog.i("App 进程启动 v${BuildConfig.VERSION_NAME}")
        logLastExitReason()
        Scheduler.scheduleNextMorning(this)
        Scheduler.scheduleNextHourlySteal(this)
    }

    private fun logLastExitReason() {
        runCatching {
            val am = getSystemService(ActivityManager::class.java) ?: return
            val last = am.getHistoricalProcessExitReasons(packageName, 0, 1).firstOrNull() ?: return
            AppLog.w("上次进程退出原因: reason=${last.reason} status=${last.status} rss=${last.rss}KB desc=${last.description}")
        }
    }
}
