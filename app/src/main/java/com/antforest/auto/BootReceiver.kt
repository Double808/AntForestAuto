package com.antforest.auto

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.antforest.auto.core.AppLog
import com.antforest.auto.data.CountdownStore
import com.antforest.auto.schedule.Scheduler

/** 开机与覆盖升级广播接收器：自动恢复常驻前台服务及全部定时任务。 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        AppLog.i("BootReceiver: ${intent.action}")
        KeepAliveService.start(ctx)
        Scheduler.scheduleNextMorning(ctx)
        Scheduler.scheduleNextHourlySteal(ctx)
        CountdownStore.scheduleNextSnipe(ctx)
    }
}
