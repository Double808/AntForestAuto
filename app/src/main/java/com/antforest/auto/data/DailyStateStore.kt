package com.antforest.auto.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class DailySummary(
    val day: String,
    val energyRainRounds: Int = 0,
    val whackMoleDone: Boolean = false,
    val patrolDone: Boolean = false,
    val chancesDone: Boolean = false,
    val rewardsDone: Boolean = false,
    val failedRewardTasks: Set<String> = emptySet()
)

/** 每日活动完成状态持久化（按 yyyyMMdd 自动跨天重置，保证幂等不重复跑）。 */
object DailyStateStore {
    private const val PREF = "daily_state"
    private fun today(): String = SimpleDateFormat("yyyyMMdd", Locale.CHINA).format(Date())

    val state = MutableStateFlow(DailySummary(today()))

    fun init(ctx: Context) {
        state.value = read(ctx)
    }

    fun read(ctx: Context): DailySummary {
        val d = today()
        val sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        if (sp.getString("day", "") != d) {
            sp.edit { clear().putString("day", d) }
            return DailySummary(d)
        }
        return DailySummary(
            day = d,
            energyRainRounds = sp.getInt("rain_rounds", 0),
            whackMoleDone = sp.getBoolean("mole_done", false),
            patrolDone = sp.getBoolean("patrol_done", false),
            chancesDone = sp.getBoolean("chances_done", false),
            rewardsDone = sp.getBoolean("rewards_done", false),
            failedRewardTasks = sp.getStringSet("failed_reward_tasks", emptySet()).orEmpty().toSet()
        )
    }

    fun markEnergyRain(ctx: Context, rounds: Int) = update(ctx) {
        it.putInt("rain_rounds", rounds.coerceAtLeast(read(ctx).energyRainRounds))
    }

    fun markWhackMole(ctx: Context) = update(ctx) { it.putBoolean("mole_done", true) }
    fun markPatrol(ctx: Context) = update(ctx) { it.putBoolean("patrol_done", true) }
    fun markChances(ctx: Context) = update(ctx) { it.putBoolean("chances_done", true) }
    fun markRewards(ctx: Context) = update(ctx) { it.putBoolean("rewards_done", true) }

    fun markRewardTaskFailed(ctx: Context, taskKey: String) {
        val clean = taskKey.trim()
        if (clean.isEmpty()) return
        val next = read(ctx).failedRewardTasks + clean
        update(ctx) { it.putStringSet("failed_reward_tasks", next) }
    }

    fun resetToday(ctx: Context) {
        val d = today()
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit { clear().putString("day", d) }
        state.value = DailySummary(d)
    }

    private fun update(ctx: Context, block: (android.content.SharedPreferences.Editor) -> Unit) {
        val d = today()
        val sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        sp.edit {
            if (sp.getString("day", "") != d) clear().putString("day", d)
            block(this)
        }
        state.value = read(ctx)
    }
}
