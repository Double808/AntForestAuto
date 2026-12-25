package com.antforest.auto

import android.content.Context
import android.graphics.Bitmap
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeout
import java.io.File
import java.text.SimpleDateFormat
import java.time.LocalTime
import java.util.Date
import java.util.Locale

/** 任务执行器：单飞（同一时间只跑一个任务）+ 总超时看门狗。 */
object TaskRunner {
    private val mutex = Mutex()
    private val stamp get() = SimpleDateFormat("MMdd_HHmmss", Locale.CHINA).format(Date())
    private var morningRetryCount = 0

    fun launch(ctx: Context, task: String, source: String) =
        App.scope.launch { run(ctx.applicationContext, task, source) }

    suspend fun run(ctx: Context, task: String, source: String) {
        val scheduledSnipe = task == "countdown_snipe" && source == "alarm"
        val scheduledMorning = task == "morning_collect" && source == "alarm"
        if (scheduledSnipe) {
            mutex.lock()
            val cutoff = System.currentTimeMillis() + 25_000
            if (!Config.snipeEnabled(ctx) || CountdownStore.entries.value.none { it.matureAtMillis <= cutoff }) {
                mutex.unlock()
                CountdownStore.scheduleNextSnipe(ctx)
                return
            }
        } else if (scheduledMorning) {
            mutex.lock()
        } else if (!mutex.tryLock()) {
            AppLog.w("任务 [$task] 被忽略：已有任务在执行")
            if (task == "hourly_steal") Scheduler.scheduleNextHourlySteal(ctx)
            return
        }
        val t0 = System.currentTimeMillis()
        KeepAliveService.start(ctx)
        AppLog.i("===== 任务开始 [$task] 来源=$source =====")
        var morningEntered = true
        try {
            withTimeout(6 * 60_000L) {
                when (task) {
                    "morning_collect" -> {
                        morningEntered = runForestRoutine(ctx, steal = true, scanCountdowns = true, runM3 = true, lockAfter = source == "alarm")
                    }
                    "force_relogin_collect" -> runForestRoutine(ctx, steal = true, scanCountdowns = true, runM3 = false, lockAfter = false, forceRelogin = true)
                    "countdown_snipe" -> runForestRoutine(ctx, steal = true, scanCountdowns = true, runM3 = false, lockAfter = source == "alarm")
                    "hourly_steal" -> runForestRoutine(ctx, steal = true, scanCountdowns = true, runM3 = false, lockAfter = source == "alarm")
                    "collect_own" -> runForestRoutine(ctx, steal = false, scanCountdowns = false, runM3 = false, lockAfter = false)
                    "scan_countdowns" -> runForestRoutine(ctx, steal = false, scanCountdowns = true, runM3 = false, lockAfter = false, collectOwn = false)
                    "energy_rain" -> runSingleM3(ctx, "energy_rain")
                    "whack_mole" -> runSingleM3(ctx, "whack_mole")
                    "patrol" -> runSingleM3(ctx, "patrol")
                    "daily_rewards" -> runSingleM3(ctx, "daily_rewards")
                    "m3_all" -> runSingleM3(ctx, "m3_all")
                    "m1_probe" -> m1Probe(ctx)
                    "dump" -> dumpCurrent(ctx, "manual")
                    "wake_only" -> wakeOnly(ctx)
                    else -> AppLog.w("未知任务: $task")
                }
            }
        } catch (e: TimeoutCancellationException) {
            AppLog.e("看门狗: 任务 [$task] 超时被终止")
        } catch (t: Throwable) {
            AppLog.e("任务 [$task] 异常", t)
        } finally {
            FastCapture.release()
            if (task == "morning_collect") {
                val nowTime = LocalTime.now()
                if (!morningEntered && source == "alarm" &&
                    !AuthGuard.isInVerifyCooldown(ctx) &&
                    nowTime.isBefore(LocalTime.of(7, 55)) &&
                    morningRetryCount < 3
                ) {
                    morningRetryCount++
                    AppLog.w("morning_collect 未能进入蚂蚁森林，2 分钟后自动重试 (第 $morningRetryCount/3 次)")
                    Scheduler.scheduleOnce(ctx, System.currentTimeMillis() + 120_000L, "morning_collect")
                } else {
                    morningRetryCount = 0
                    Scheduler.scheduleNextMorning(ctx)
                }
            }
            if (task == "hourly_steal") Scheduler.scheduleNextHourlySteal(ctx)
            AppLog.i("===== 任务结束 [$task] 耗时 ${System.currentTimeMillis() - t0}ms =====")
            mutex.unlock()
            if (scheduledSnipe) CountdownStore.scheduleNextSnipe(ctx)
        }
    }

    /** 打开蚂蚁森林主页，自动处理掉线重登 / 主力机避让 / 验证熔断。返回是否成功进入自己森林。 */
    private suspend fun openOwnForest(
        ctx: Context,
        svc: AutoService,
        forceRelogin: Boolean = false
    ): Pair<Boolean, List<String>> {
        ctx.startActivity(WakeActivity.intent(ctx, AlipayPage.FOREST_SCHEME))
        AppLog.i("已通过前台跳板发送 Scheme 直达蚂蚁森林")

        val tLaunch = System.currentTimeMillis()
        var state = PageState.NOT_ALIPAY
        var last: PageState? = null
        var texts: List<String> = emptyList()
        var splashRetried = false

        while (System.currentTimeMillis() - tLaunch < 24_000L) {
            delay(800)
            val pkg = svc.activePackage()
            texts = svc.collectTexts(AlipayPage.PKG)
            state = AlipayPage.classify(pkg, texts)
            if (state != last) {
                AppLog.i("页面: +${System.currentTimeMillis() - tLaunch}ms pkg=$pkg state=$state 文字数=${texts.size}")
                last = state
            }
            if (state == PageState.FOREST || state == PageState.KICKED ||
                state == PageState.LOGIN || state == PageState.VERIFY
            ) break
            // 支付宝偶发卡在纯白启动页 (state=ALIPAY_OTHER, texts=0)，10s 后回桌面重发一次 Scheme 自愈
            if (!splashRetried && state == PageState.ALIPAY_OTHER && texts.isEmpty() &&
                System.currentTimeMillis() - tLaunch >= 10_000L
            ) {
                splashRetried = true
                AppLog.w("支付宝疑似卡在启动页 (texts=0)，回桌面重新直达蚂蚁森林")
                svc.home()
                delay(700)
                ctx.startActivity(WakeActivity.intent(ctx, AlipayPage.FOREST_SCHEME))
            }
        }

        if (state == PageState.KICKED || state == PageState.LOGIN || state == PageState.VERIFY) {
            val decision = if (forceRelogin && state != PageState.VERIFY) {
                AppLog.i("AuthGuard: 强制测试重登模式 (state=$state)")
                AuthGuard.Decision.RELOGIN
            } else {
                AuthGuard.decide(ctx, state)
            }
            when (decision) {
                AuthGuard.Decision.RELOGIN -> {
                    val ok = AuthGuard.attemptRelogin(ctx, svc)
                    if (!ok) return false to emptyList()
                    // 重登成功后重新直达蚂蚁森林（给足加载时间）
                    ctx.startActivity(WakeActivity.intent(ctx, AlipayPage.FOREST_SCHEME))
                    val t2 = System.currentTimeMillis()
                    while (System.currentTimeMillis() - t2 < 18_000L) {
                        delay(800)
                        texts = svc.collectTexts(AlipayPage.PKG)
                        state = AlipayPage.classify(svc.activePackage(), texts)
                        if (state == PageState.FOREST || state == PageState.VERIFY) break
                    }
                }
                AuthGuard.Decision.SKIP_YIELD_TO_MAIN_PHONE -> {
                    AppLog.i("当前不在安全重登窗口，让位主力机，本次跳过")
                    return false to emptyList()
                }
                AuthGuard.Decision.ABORT_VERIFY -> {
                    AppLog.w("安全验证熔断，本次跳过")
                    return false to emptyList()
                }
                AuthGuard.Decision.CONTINUE -> Unit
            }
        }

        if (state != PageState.FOREST) {
            AppLog.w("未能进入蚂蚁森林 (state=$state)")
            dumpCurrent(ctx, "open_fail_${state.name.lowercase()}")
            return false to texts
        }

        // 等 Canvas 能量球动画落稳
        Human.sleep(1800, 2400)
        texts = svc.collectTexts(AlipayPage.PKG)
        return true to texts
    }

    /** M2+M3 完整收割流程：收自己 → 偷好友（双击卡） → 扫好友倒计时 → 可选执行 M3 日常活动。返回是否成功进入蚂蚁森林。 */
    private suspend fun runForestRoutine(
        ctx: Context,
        steal: Boolean,
        scanCountdowns: Boolean,
        runM3: Boolean,
        lockAfter: Boolean,
        collectOwn: Boolean = true,
        forceRelogin: Boolean = false
    ): Boolean {
        val svc = AutoService.instance ?: run {
            AppLog.e("无障碍服务未连接，终止"); return false
        }
        val wl = DeviceCtl.acquireScreen(ctx, 5 * 60_000L)
        try {
            delay(500)
            if (!DeviceCtl.ensureUnlocked(ctx, svc)) return false
            DeviceCtl.waitNetwork(ctx, 15_000)

            val (entered, ownTexts) = openOwnForest(ctx, svc, forceRelogin = forceRelogin)
            if (!entered) return false

            val doubleClick = CollectEngine.detectDoubleClickActive(ctx, ownTexts)
            AppLog.i("双击卡状态: active=$doubleClick (模式=${Config.doubleClickMode(ctx)})")

            val nowBeforeCollect = System.currentTimeMillis()
            val dueOwn = CountdownStore.entries.value
                .filter { it.own && it.matureAtMillis in (nowBeforeCollect - 3_000L)..(nowBeforeCollect + 25_000L) }
                .minByOrNull { it.matureAtMillis }
            val nextDue = dueOwn ?: CountdownStore.entries.value
                .filter { it.matureAtMillis in (nowBeforeCollect - 3_000L)..(nowBeforeCollect + 25_000L) }
                .minByOrNull { it.matureAtMillis }

            if (collectOwn && scanCountdowns && !runM3 && nextDue != null) {
                val targetAt = if (nextDue.own) nextDue.matureAtMillis else nextDue.matureAtMillis + 500L
                val wait = targetAt - System.currentTimeMillis()
                if (wait in 1..25_000L) {
                    AppLog.i("等待${if (nextDue.own) "自己" else "好友"}能量成熟 (${wait}ms) @ ${nextDue.formatTime()}")
                    delay(wait)
                }
            }

            var ownClicks = 0
            if (collectOwn) {
                if (dueOwn != null) {
                    val deadline = maxOf(dueOwn.matureAtMillis + 4_500L, System.currentTimeMillis() + 2_500L)
                    while (true) {
                        ownClicks += CollectEngine.collectCurrentForest(svc, isFriend = false, doubleClick = false)
                        if (ownClicks > 0 || System.currentTimeMillis() >= deadline) break
                        delay(650)
                    }
                } else {
                    ownClicks = CollectEngine.collectCurrentForest(svc, isFriend = false, doubleClick = false)
                }
                val consumeAt = if (ownClicks > 0 && dueOwn != null) {
                    maxOf(System.currentTimeMillis(), dueOwn.matureAtMillis)
                } else {
                    System.currentTimeMillis()
                }
                CountdownStore.consumeDue(ctx, consumeAt, ownOnly = !scanCountdowns)
                AppLog.i("自己森林收取完成: 点击 $ownClicks 次")
                // 若收自己球时误点了活动气泡跳出森林首页（如「我的活力值」），先返回并确认回到首页
                if (ownClicks > 0) {
                    val textsAfter = svc.collectTexts(AlipayPage.PKG)
                    val titleAfter = CollectEngine.readPageTitle(svc)
                    val leftHome = (titleAfter.isNotEmpty() && titleAfter != "蚂蚁森林") ||
                        textsAfter.any { it.contains("我的活力值") || it.contains("限时挑战") }
                    if (leftHome) {
                        AppLog.w("收自己后检测到离开森林首页 [title=$titleAfter]，重新回到蚂蚁森林")
                        openOwnForest(ctx, svc)
                    }
                }
            }
            if (collectOwn || scanCountdowns) CollectEngine.scanOwnCountdowns(ctx, svc)
            if (collectOwn) {
                // 若下一颗自己能量将在 35 秒内成熟，绝不息屏重唤（避免唤醒+冷启错失成熟瞬间），直接原地等待收取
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
                        roundClicks += CollectEngine.collectCurrentForest(svc, isFriend = false, doubleClick = false)
                        if (roundClicks > 0 || System.currentTimeMillis() >= deadline) break
                        delay(650)
                    }
                    ownClicks += roundClicks
                    val consumeAt = if (roundClicks > 0) {
                        maxOf(System.currentTimeMillis(), imminentOwn.matureAtMillis)
                    } else {
                        System.currentTimeMillis()
                    }
                    CountdownStore.consumeDue(ctx, consumeAt, ownOnly = !scanCountdowns)
                    AppLog.i("原地蹲点自己森林完成: 点击 $roundClicks 次")
                    CollectEngine.scanOwnCountdowns(ctx, svc)
                }
                CountdownStore.scheduleNextSnipe(ctx)
            }

            val nextOwnSoonMs = if (!runM3) {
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
            } else if (steal) {
                val (v, c, ab) = CollectEngine.stealFriends(ctx, svc, doubleClickHint = doubleClick)
                friendVisits = v
                friendClicks = c
                aborted = ab
                AppLog.i("好友偷取汇总: 访问 $v 位好友，共点击 $c 次，验证中断=$ab")
            }

            var cdFound = 0
            if (scanCountdowns && !aborted && nextOwnSoonMs == null) {
                // 重新直达自己森林主页，保证从顶部开始往下滑进入排行榜
                if (steal && friendVisits > 0) {
                    val (reEntered, _) = openOwnForest(ctx, svc)
                    if (!reEntered) return true
                }
                cdFound = CollectEngine.scanFriendCountdowns(ctx, svc)
            }

            if (runM3 && !aborted) {
                executeM3Plugins(ctx, svc, "m3_all")
            }

            AppLog.i("本次战报: 自己点击=$ownClicks 好友数=$friendVisits 好友点击=$friendClicks 倒计时=$cdFound 双击卡=$doubleClick")
            Human.sleep(600, 900)
            svc.home()
            delay(600)
            return true
        } finally {
            if (wl.isHeld) wl.release()
            if (lockAfter) {
                delay(300)
                val ok = AutoService.instance?.lockScreen() ?: false
                AppLog.i("息屏: performGlobalAction(LOCK_SCREEN)=$ok")
            }
        }
    }

    /** 单独测试/运行某一项或全部 M3 活动（能量雨 / 打地鼠 / 保护地巡护 / 日常领奖励）。 */
    private suspend fun runSingleM3(ctx: Context, which: String) {
        val svc = AutoService.instance ?: run {
            AppLog.e("无障碍服务未连接，终止"); return
        }
        val wl = DeviceCtl.acquireScreen(ctx, 5 * 60_000L)
        try {
            delay(500)
            if (!DeviceCtl.ensureUnlocked(ctx, svc)) return
            DeviceCtl.waitNetwork(ctx, 15_000)
            executeM3Plugins(ctx, svc, which)
            Human.sleep(600, 900)
            svc.home()
        } finally {
            if (wl.isHeld) wl.release()
        }
    }

    private suspend fun executeM3Plugins(ctx: Context, svc: AutoService, which: String) {
        val all = which == "m3_all"
        val rain = (which == "energy_rain" || (all && Config.energyRainEnabled(ctx))) &&
            DailyStateStore.read(ctx).energyRainRounds < 2
        val mole = (which == "whack_mole" || (all && Config.whackMoleEnabled(ctx))) &&
            !DailyStateStore.read(ctx).whackMoleDone
        // 授权页可能把本应用带回前台，进入森林前只请求一次。
        if (rain || mole) FastCapture.ensureReady(ctx, 3500L)
        if (rain) {
            if (openOwnForest(ctx, svc).first) EnergyRainPlugin.run(ctx, svc)
        }
        if (mole) {
            if (openOwnForest(ctx, svc).first) WhackMolePlugin.run(ctx, svc)
        }
        if ((which == "patrol" || (all && Config.patrolEnabled(ctx))) &&
            !DailyStateStore.read(ctx).patrolDone
        ) {
            if (openOwnForest(ctx, svc).first) PatrolAndRewardsPlugin.runPatrol(ctx, svc)
        }
        if ((which == "daily_rewards" || (all && Config.dailyRewardsEnabled(ctx))) &&
            !DailyStateStore.read(ctx).rewardsDone
        ) {
            if (openOwnForest(ctx, svc).first) PatrolAndRewardsPlugin.runDailyRewards(ctx, svc)
        }
    }

    /** M1 底座全链路探针（保留用于诊断）。 */
    private suspend fun m1Probe(ctx: Context) {
        val svc = AutoService.instance ?: run {
            AppLog.e("无障碍服务未连接，终止"); return
        }
        AppLog.i("初始: 亮屏=${DeviceCtl.isInteractive(ctx)} 锁屏=${DeviceCtl.isKeyguardLocked(ctx)} 安全锁=${DeviceCtl.isDeviceSecure(ctx)}")
        val wl = DeviceCtl.acquireScreen(ctx, 3 * 60_000L)
        try {
            delay(600)
            if (!DeviceCtl.ensureUnlocked(ctx, svc)) return
            DeviceCtl.waitNetwork(ctx, 15_000)
            val (_, texts) = openOwnForest(ctx, svc)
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

    private suspend fun wakeOnly(ctx: Context) {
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

    /** 保存截图 + 控件树到 filesDir/dumps/ 。 */
    suspend fun dumpCurrent(ctx: Context, tag: String) {
        val svc = AutoService.instance ?: run { AppLog.e("dump: 无障碍未连接"); return }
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

    private const val MAX_DUMP_FILES = 20

    private fun cleanupDumps(dir: File) {
        val files = dir.listFiles()?.filter { it.isFile } ?: return
        if (files.size <= MAX_DUMP_FILES) return
        files.sortedBy { it.lastModified() }
            .take(files.size - MAX_DUMP_FILES)
            .forEach { runCatching { it.delete() } }
    }
}
