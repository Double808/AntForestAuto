package com.antforest.auto.task

import android.content.Context
import com.antforest.auto.AutoService
import com.antforest.auto.alipay.ForestNavigator
import com.antforest.auto.core.AppLog
import com.antforest.auto.core.DeviceCtl
import com.antforest.auto.core.Human
import com.antforest.auto.data.Config
import com.antforest.auto.data.DailyStateStore
import com.antforest.auto.data.DailySummary
import com.antforest.auto.game.plugins.ChanceTasks
import com.antforest.auto.game.plugins.DailyRewardsPlugin
import com.antforest.auto.game.plugins.EnergyRainPlugin
import com.antforest.auto.game.plugins.PatrolPlugin
import com.antforest.auto.game.plugins.WhackMolePlugin
import com.antforest.auto.vision.FastCapture
import kotlinx.coroutines.delay

/**
 * M3 日常活动编排用例（能量雨 / 打地鼠 / 保护地巡护 / 日常领奖励）。
 */
object M3ActivitiesUseCase {

    fun hasPendingActivities(
        daily: DailySummary,
        rainEnabled: Boolean,
        moleEnabled: Boolean,
        patrolEnabled: Boolean,
        rewardsEnabled: Boolean,
        chancesEnabled: Boolean = false
    ): Boolean =
        (rainEnabled && daily.energyRainRounds < 2) ||
            (moleEnabled && !daily.whackMoleDone) ||
            (patrolEnabled && !daily.patrolDone) ||
            (rewardsEnabled && !daily.rewardsDone) ||
            (chancesEnabled && !daily.chancesDone)

    fun hasPendingActivities(ctx: Context): Boolean =
        hasPendingActivities(
            daily = DailyStateStore.read(ctx),
            rainEnabled = Config.energyRainEnabled(ctx),
            moleEnabled = Config.whackMoleEnabled(ctx),
            patrolEnabled = Config.patrolEnabled(ctx),
            rewardsEnabled = Config.dailyRewardsEnabled(ctx),
            chancesEnabled = Config.chancesEnabled(ctx)
        )

    suspend fun runStandalone(ctx: Context, target: TaskType, lockAfter: Boolean = true) {
        val svc = AutoService.instance ?: run {
            AppLog.e("无障碍服务未连接，终止")
            return
        }
        val wl = DeviceCtl.acquireScreen(ctx, if (Config.isAiReady(ctx)) 20 * 60_000L else 11 * 60_000L)
        try {
            delay(500)
            if (!DeviceCtl.ensureUnlocked(ctx, svc)) return
            DeviceCtl.waitNetwork(ctx, 15_000)
            executeInSession(ctx, svc, target)
            Human.sleep(600, 900)
            svc.home()
            delay(600)
        } finally {
            if (wl.isHeld) wl.release()
            if (lockAfter) {
                delay(300)
                val ok = AutoService.instance?.lockScreen() ?: false
                AppLog.i("息屏: performGlobalAction(LOCK_SCREEN)=$ok")
            }
        }
    }

    suspend fun executeInSession(
        ctx: Context,
        svc: AutoService,
        target: TaskType,
        requireFastCapture: Boolean = false
    ) {
        val all = target == TaskType.M3_ALL
        val rain = (target == TaskType.ENERGY_RAIN || (all && Config.energyRainEnabled(ctx))) &&
            DailyStateStore.read(ctx).energyRainRounds < 2
        val mole = (target == TaskType.WHACK_MOLE || (all && Config.whackMoleEnabled(ctx))) &&
            !DailyStateStore.read(ctx).whackMoleDone

        // 录屏授权页可能把本应用带回前台，进入森林前只请求一次。
        val fastCaptureReady = if (rain || mole) FastCapture.ensureReady(ctx, 3500L) else true
        val allowFastGames = fastCaptureReady || !requireFastCapture
        if ((rain || mole) && !allowFastGames) {
            AppLog.w("M3 活动: 无人值守高速截屏未就绪，跳过能量雨/打地鼠以保留今日次数")
        }

        val dumpOnFail: suspend (String) -> Unit = { tag -> DiagnosticDumper.dumpCurrent(ctx, tag) }

        if (rain && allowFastGames && ForestNavigator.openOwnForest(ctx, svc, onFailureDump = dumpOnFail).entered) {
            EnergyRainPlugin.run(ctx, svc)
        }
        if (mole && allowFastGames && ForestNavigator.openOwnForest(ctx, svc, onFailureDump = dumpOnFail).entered) {
            WhackMolePlugin.run(ctx, svc)
        }
        val runPatrol = target == TaskType.PATROL ||
            (all && Config.patrolEnabled(ctx) && !DailyStateStore.read(ctx).patrolDone)
        if (runPatrol) {
            if (ForestNavigator.openOwnForest(ctx, svc, onFailureDump = dumpOnFail).entered) {
                PatrolPlugin.run(ctx, svc, force = target == TaskType.PATROL)
            }
        }
        if (target == TaskType.EARN_CHANCES ||
            (all && Config.chancesEnabled(ctx) && !DailyStateStore.read(ctx).chancesDone)
        ) {
            if (ChanceTasks.isOpen(svc) || DailyRewardsPlugin.isDrawerOpen(svc) ||
                ForestNavigator.openOwnForest(ctx, svc, onFailureDump = dumpOnFail).entered
            ) {
                if (ChanceTasks.run(ctx, svc)) DailyStateStore.markChances(ctx)
            }
        }
        val runRewards = target == TaskType.DAILY_REWARDS ||
            (all && Config.dailyRewardsEnabled(ctx) && !DailyStateStore.read(ctx).rewardsDone)
        if (runRewards) {
            if (ForestNavigator.openOwnForest(ctx, svc, onFailureDump = dumpOnFail).entered) {
                DailyRewardsPlugin.run(ctx, svc, force = target == TaskType.DAILY_REWARDS)
            }
        }
    }
}
