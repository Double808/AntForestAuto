package com.antforest.auto.task

import android.content.Context
import com.antforest.auto.AutoService
import com.antforest.auto.alipay.AlipayPage
import com.antforest.auto.alipay.ForestNavigator
import com.antforest.auto.collect.DoubleClickPolicy
import com.antforest.auto.collect.FriendForestStealer
import com.antforest.auto.collect.LeaderboardScanner
import com.antforest.auto.collect.OwnForestCollector
import com.antforest.auto.core.AppLog
import com.antforest.auto.core.DeviceCtl
import com.antforest.auto.core.Human
import com.antforest.auto.data.Config
import com.antforest.auto.data.CountdownStore
import kotlinx.coroutines.delay

data class ForestRoutineSpec(
    val collectOwn: Boolean = true,
    val steal: Boolean,
    val scanCountdowns: Boolean,
    val runM3: Boolean,
    val lockAfter: Boolean,
    val forceRelogin: Boolean = false,
    val requireFastCapture: Boolean = false
)

/**
 * M2+M3 蚂蚁森林收割主流程编排用例：
 * 亮屏解锁 → 进入森林 → 临期蹲点精准等待 → 收自己能量（含 35s 内原地连蹲） → 偷好友 → 扫排行榜倒计时 → 可选执行 M3 活动 → 回桌面与息屏。
 */
object ForestRoutineUseCase {

    suspend fun execute(ctx: Context, spec: ForestRoutineSpec): Boolean {
        val svc = AutoService.instance ?: run {
            AppLog.e("无障碍服务未连接，终止")
            return false
        }
        val aiReady = Config.isAiReady(ctx)
        val wlMs = when {
            spec.runM3 && aiReady -> 20 * 60_000L
            spec.runM3 -> 11 * 60_000L
            aiReady -> 10 * 60_000L
            else -> 5 * 60_000L
        }
        val wl = DeviceCtl.acquireScreen(ctx, wlMs)
        val dumpOnFail: suspend (String) -> Unit = { tag -> DiagnosticDumper.dumpCurrent(ctx, tag) }
        try {
            delay(500)
            if (!DeviceCtl.ensureUnlocked(ctx, svc)) return false
            DeviceCtl.waitNetwork(ctx, 15_000)

            val (entered, ownTexts) = ForestNavigator.openOwnForest(
                ctx = ctx,
                svc = svc,
                forceRelogin = spec.forceRelogin,
                onFailureDump = dumpOnFail
            )
            if (!entered) return false

            val doubleClick = DoubleClickPolicy.detectActive(ctx, ownTexts)
            AppLog.i("双击卡状态: active=$doubleClick (模式=${Config.doubleClickMode(ctx)})")

            val nowBeforeCollect = System.currentTimeMillis()
            val dueOwn = CountdownStore.entries.value
                .filter { it.own && it.matureAtMillis in (nowBeforeCollect - 3_000L)..(nowBeforeCollect + 25_000L) }
                .minByOrNull { it.matureAtMillis }
            val nextDue = dueOwn ?: CountdownStore.entries.value
                .filter { it.matureAtMillis in (nowBeforeCollect - 3_000L)..(nowBeforeCollect + 25_000L) }
                .minByOrNull { it.matureAtMillis }

            if (spec.collectOwn && spec.scanCountdowns && !spec.runM3 && nextDue != null) {
                val targetAt = if (nextDue.own) nextDue.matureAtMillis else nextDue.matureAtMillis + 500L
                val wait = targetAt - System.currentTimeMillis()
                if (wait in 1..25_000L) {
                    AppLog.i("等待${if (nextDue.own) "自己" else "好友"}能量成熟 (${wait}ms) @ ${nextDue.formatTime()}")
                    delay(wait)
                }
            }

            var ownClicks = 0
            if (spec.collectOwn) {
                if (dueOwn != null) {
                    val deadline = maxOf(dueOwn.matureAtMillis + 4_500L, System.currentTimeMillis() + 2_500L)
                    while (true) {
                        ownClicks += OwnForestCollector.collectEnergyBalls(svc, isFriend = false, doubleClick = false)
                        if (ownClicks > 0 || System.currentTimeMillis() >= deadline) break
                        delay(650)
                    }
                } else {
                    ownClicks = OwnForestCollector.collectEnergyBalls(svc, isFriend = false, doubleClick = false)
                }
                val consumeAt = if (ownClicks > 0 && dueOwn != null) {
                    maxOf(System.currentTimeMillis(), dueOwn.matureAtMillis)
                } else {
                    System.currentTimeMillis()
                }
                CountdownStore.consumeDue(ctx, consumeAt, ownOnly = true)
                AppLog.i("自己森林收取完成: 点击 $ownClicks 次")

                if (ownClicks > 0) {
                    val textsAfter = svc.collectTexts(AlipayPage.PKG)
                    val titleAfter = ForestNavigator.readPageTitle(svc)
                    val leftHome = (titleAfter.isNotEmpty() && !AlipayPage.isOwnForestTitle(titleAfter)) ||
                        textsAfter.any { it.contains("我的活力值") || it.contains("限时挑战") }
                    if (leftHome) {
                        AppLog.w("收自己后检测到离开森林首页 [title=$titleAfter]，重新回到蚂蚁森林")
                        ForestNavigator.openOwnForest(ctx, svc, onFailureDump = dumpOnFail)
                    }
                }
            }

            if (spec.collectOwn || spec.scanCountdowns) {
                OwnForestCollector.scanOwnCountdowns(ctx, svc)
            }

            if (spec.collectOwn) {
                // 若下一颗自己能量将在 35 秒内成熟，原地等待收取，避免息屏重唤错过成熟瞬间
                var inPlaceRounds = 0
                while (inPlaceRounds < 5) {
                    val imminentOwn = CountdownStore.entries.value
                        .filter { it.own }
                        .minByOrNull { it.matureAtMillis }
                        ?.takeIf { it.matureAtMillis - System.currentTimeMillis() in -1_000L..35_000L }
                        ?: break
                    inPlaceRounds++
                    val waitMs = imminentOwn.matureAtMillis - System.currentTimeMillis()
                    AppLog.i("自己能量即将成熟，原地等待 (${waitMs.coerceAtLeast(0)}ms) @ ${imminentOwn.formatTime()}")
                    if (waitMs > 0) delay(waitMs)
                    val deadline = maxOf(imminentOwn.matureAtMillis + 4_500L, System.currentTimeMillis() + 2_500L)
                    var roundClicks = 0
                    while (true) {
                        roundClicks += OwnForestCollector.collectEnergyBalls(svc, isFriend = false, doubleClick = false)
                        if (roundClicks > 0 || System.currentTimeMillis() >= deadline) break
                        delay(650)
                    }
                    ownClicks += roundClicks
                    val consumeAt = if (roundClicks > 0) {
                        maxOf(System.currentTimeMillis(), imminentOwn.matureAtMillis)
                    } else {
                        System.currentTimeMillis()
                    }
                    CountdownStore.consumeDue(ctx, consumeAt, ownOnly = true)
                    AppLog.i("原地蹲点自己森林完成: 点击 $roundClicks 次")
                    OwnForestCollector.scanOwnCountdowns(ctx, svc)
                }
                CountdownStore.scheduleNextSnipe(ctx)
            }

            val nextOwnSoonMs = if (!spec.runM3) {
                CountdownStore.entries.value
                    .filter { it.own }
                    .minOfOrNull { it.matureAtMillis - System.currentTimeMillis() }
                    ?.takeIf { it in 1..90_000L }
            } else null

            var friendVisits = 0
            var friendClicks = 0
            var aborted = false
            if (nextOwnSoonMs != null) {
                AppLog.i("下一颗自己能量将在 ${nextOwnSoonMs / 1000}s 后成熟，跳过本轮好友偷取以防阻塞")
            } else if (spec.steal) {
                val res = FriendForestStealer.stealFriends(ctx, svc, doubleClickHint = doubleClick)
                friendVisits = res.visits
                friendClicks = res.clicks
                aborted = res.verifyAborted
                if (!aborted) {
                    CountdownStore.consumeDue(ctx, System.currentTimeMillis(), ownOnly = false)
                }
                AppLog.i("好友偷取汇总: 访问 $friendVisits 位好友，共点击 $friendClicks 次，验证中断=$aborted")
            }

            var cdFound = 0
            if (spec.scanCountdowns && !aborted && nextOwnSoonMs == null) {
                if (spec.steal && friendVisits > 0) {
                    val reEntered = ForestNavigator.openOwnForest(ctx, svc, onFailureDump = dumpOnFail).entered
                    if (!reEntered) return true
                }
                cdFound = LeaderboardScanner.scanFriendCountdowns(ctx, svc)
            }

            if (spec.runM3 && !aborted) {
                M3ActivitiesUseCase.executeInSession(
                    ctx = ctx,
                    svc = svc,
                    target = TaskType.M3_ALL,
                    requireFastCapture = spec.requireFastCapture
                )
            }

            AppLog.i("本次战报: 自己点击=$ownClicks 好友数=$friendVisits 好友点击=$friendClicks 倒计时=$cdFound 双击卡=$doubleClick")
            Human.sleep(600, 900)
            svc.home()
            delay(600)
            return true
        } finally {
            if (wl.isHeld) wl.release()
            if (spec.lockAfter) {
                delay(300)
                val ok = AutoService.instance?.lockScreen() ?: false
                AppLog.i("息屏: performGlobalAction(LOCK_SCREEN)=$ok")
            }
        }
    }
}
