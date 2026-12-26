package com.antforest.auto.task

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.antforest.auto.App
import com.antforest.auto.KeepAliveService
import com.antforest.auto.alipay.AuthGuard
import com.antforest.auto.core.AppLog
import com.antforest.auto.data.Config
import com.antforest.auto.data.CountdownStore
import com.antforest.auto.schedule.ScheduleCalculator
import com.antforest.auto.schedule.Scheduler
import com.antforest.auto.vision.FastCapture
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeout
import java.time.LocalTime

/**
 * 任务调度执行器：单飞互斥（同一时间只跑一个任务）+ 6 分钟总超时看门狗 + 结束后闹钟续约/失败重试。
 */
object TaskRunner {
    private const val WATCHDOG_TIMEOUT_MS = 6 * 60_000L
    private const val WATCHDOG_M3_TIMEOUT_MS = 11 * 60_000L
    private const val WATCHDOG_AI_TIMEOUT_MS = 10 * 60_000L
    private const val WATCHDOG_AI_M3_TIMEOUT_MS = 20 * 60_000L
    private val mutex = Mutex()
    private val running = MutableStateFlow(false)
    val isRunning = running.asStateFlow()
    private var morningRetryCount = 0

    fun launch(ctx: Context, task: TaskType, source: String) =
        launch(ctx, task.id, source)

    fun launch(ctx: Context, task: String, source: String) =
        App.scope.launch { run(ctx.applicationContext, task, source) }

    suspend fun dumpCurrent(ctx: Context, tag: String) =
        DiagnosticDumper.dumpCurrent(ctx, tag)

    suspend fun run(ctx: Context, rawTask: String, source: String) {
        val taskType = TaskType.fromId(rawTask)
        val scheduledSnipe = taskType == TaskType.COUNTDOWN_SNIPE && source == "alarm"
        val scheduledMorning = taskType == TaskType.MORNING_COLLECT && source == "alarm"

        if (scheduledSnipe || scheduledMorning) {
            mutex.lock()
        } else if (!mutex.tryLock()) {
            AppLog.w("任务 [$rawTask] 被忽略：已有任务在执行")
            if (taskType == TaskType.HOURLY_STEAL) Scheduler.scheduleNextHourlySteal(ctx)
            return
        }

        try {
            if (scheduledSnipe) {
                val cutoff = System.currentTimeMillis() + 25_000
                if (!Config.snipeEnabled(ctx) || CountdownStore.entries.value.none { it.matureAtMillis <= cutoff }) return
            }
            running.value = true
            executeLocked(ctx, taskType, rawTask, source)
        } finally {
            running.value = false
            mutex.unlock()
            if (scheduledSnipe) CountdownStore.scheduleNextSnipe(ctx)
        }
    }

    private suspend fun executeLocked(ctx: Context, taskType: TaskType?, rawTask: String, source: String) {
        val t0 = System.currentTimeMillis()
        KeepAliveService.start(ctx)
        AppLog.i("===== 任务开始 [$rawTask] 来源=$source =====")
        var morningEntered = true

        val willRunM3 = when (taskType) {
            TaskType.MORNING_COLLECT, TaskType.HOURLY_STEAL ->
                ScheduleCalculator.shouldTriggerDailyActivities(taskType, LocalTime.now()) &&
                    M3ActivitiesUseCase.hasPendingActivities(ctx)
            TaskType.M3_ALL, TaskType.DAILY_REWARDS, TaskType.EARN_CHANCES -> true
            else -> false
        }
        val aiReady = Config.isAiReady(ctx)
        val watchdogMs = when {
            willRunM3 && aiReady -> WATCHDOG_AI_M3_TIMEOUT_MS
            willRunM3 -> WATCHDOG_M3_TIMEOUT_MS
            aiReady -> WATCHDOG_AI_TIMEOUT_MS
            else -> WATCHDOG_TIMEOUT_MS
        }

        try {
            withTimeout(watchdogMs) {
                when (taskType) {
                    TaskType.MORNING_COLLECT -> {
                        morningEntered = ForestRoutineUseCase.execute(
                            ctx,
                            ForestRoutineSpec(
                                steal = true,
                                scanCountdowns = true,
                                runM3 = willRunM3,
                                lockAfter = true,
                                requireFastCapture = source == "alarm"
                            )
                        )
                    }
                    TaskType.FORCE_RELOGIN_COLLECT -> {
                        ForestRoutineUseCase.execute(
                            ctx,
                            ForestRoutineSpec(
                                steal = true,
                                scanCountdowns = true,
                                runM3 = false,
                                lockAfter = true,
                                forceRelogin = true
                            )
                        )
                    }
                    TaskType.COUNTDOWN_SNIPE -> {
                        ForestRoutineUseCase.execute(
                            ctx,
                            ForestRoutineSpec(
                                steal = true,
                                scanCountdowns = true,
                                runM3 = false,
                                lockAfter = true
                            )
                        )
                    }
                    TaskType.HOURLY_STEAL -> {
                        ForestRoutineUseCase.execute(
                            ctx,
                            ForestRoutineSpec(
                                steal = true,
                                scanCountdowns = true,
                                runM3 = willRunM3,
                                lockAfter = true,
                                requireFastCapture = source == "alarm"
                            )
                        )
                    }
                    TaskType.COLLECT_OWN -> {
                        ForestRoutineUseCase.execute(
                            ctx,
                            ForestRoutineSpec(
                                steal = false,
                                scanCountdowns = false,
                                runM3 = false,
                                lockAfter = true
                            )
                        )
                    }
                    TaskType.SCAN_COUNTDOWNS -> {
                        ForestRoutineUseCase.execute(
                            ctx,
                            ForestRoutineSpec(
                                collectOwn = false,
                                steal = false,
                                scanCountdowns = true,
                                runM3 = false,
                                lockAfter = true
                            )
                        )
                    }
                    TaskType.ENERGY_RAIN,
                    TaskType.WHACK_MOLE,
                    TaskType.PATROL,
                    TaskType.EARN_CHANCES,
                    TaskType.DAILY_REWARDS,
                    TaskType.M3_ALL -> M3ActivitiesUseCase.runStandalone(ctx, taskType, lockAfter = true)
                    TaskType.M1_PROBE -> DiagnosticDumper.runM1Probe(ctx)
                    TaskType.DUMP -> DiagnosticDumper.dumpCurrent(ctx, "manual")
                    TaskType.WAKE_ONLY -> DiagnosticDumper.runWakeOnly(ctx)
                    null -> AppLog.w("未知任务: $rawTask")
                }
            }
        } catch (_: TimeoutCancellationException) {
            AppLog.e("看门狗: 任务 [$rawTask] 超时被终止")
        } catch (t: Throwable) {
            AppLog.e("任务 [$rawTask] 异常", t)
        } finally {
            FastCapture.release()
            if (taskType == TaskType.MORNING_COLLECT) {
                val shouldRetry = ScheduleCalculator.shouldRetryMorning(
                    enteredForest = morningEntered,
                    source = source,
                    inVerifyCooldown = AuthGuard.isInVerifyCooldown(ctx),
                    nowTime = LocalTime.now(),
                    currentRetryCount = morningRetryCount
                )
                if (shouldRetry) {
                    morningRetryCount++
                    AppLog.w(
                        "morning_collect 未能进入蚂蚁森林，2 分钟后自动重试 " +
                            "(第 $morningRetryCount/${ScheduleCalculator.MAX_MORNING_RETRIES} 次)"
                    )
                    Scheduler.scheduleOnce(
                        ctx,
                        System.currentTimeMillis() + ScheduleCalculator.MORNING_RETRY_DELAY_MS,
                        TaskType.MORNING_COLLECT
                    )
                } else {
                    morningRetryCount = 0
                    Scheduler.scheduleNextMorning(ctx)
                }
            }
            if (taskType == TaskType.HOURLY_STEAL) Scheduler.scheduleNextHourlySteal(ctx)
            AppLog.i("===== 任务结束 [$rawTask] 耗时 ${System.currentTimeMillis() - t0}ms =====")
        }
    }
}
