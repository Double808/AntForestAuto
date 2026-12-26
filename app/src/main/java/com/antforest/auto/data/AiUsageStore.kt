package com.antforest.auto.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class AiUsageSummary(
    val day: String,
    val todayCalls: Int = 0,
    val todayFailedCalls: Int = 0,
    val todayPromptTokens: Long = 0L,
    val todayCompletionTokens: Long = 0L,
    val todayTotalTokens: Long = 0L,
    val totalCalls: Int = 0,
    val totalFailedCalls: Int = 0,
    val totalPromptTokens: Long = 0L,
    val totalCompletionTokens: Long = 0L,
    val totalTotalTokens: Long = 0L,
    val lastScene: String = "",
    val lastModel: String = "",
    val lastLatencyMs: Long = 0L,
    val lastTotalTokens: Long = 0L,
    val lastStatus: String = ""
)

object AiUsageFormatter {
    fun formatTokens(tokens: Long): String = when {
        tokens >= 1_000_000L -> String.format(Locale.US, "%.2fM", tokens / 1_000_000.0)
        tokens >= 10_000L -> String.format(Locale.US, "%.1fK", tokens / 1_000.0)
        else -> String.format(Locale.US, "%,d", tokens)
    }
}

/** AI 视觉辅助 Token 消耗统计（今日按 yyyyMMdd 自动归零 + 历史累计持久化）。 */
object AiUsageStore {
    private const val PREF = "ai_usage"
    private fun today(): String = SimpleDateFormat("yyyyMMdd", Locale.CHINA).format(Date())

    val state = MutableStateFlow(AiUsageSummary(today()))

    fun init(ctx: Context) {
        state.value = read(ctx)
    }

    fun read(ctx: Context): AiUsageSummary {
        val d = today()
        val sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val sameDay = sp.getString("day", "") == d
        if (!sameDay) {
            sp.edit {
                putString("day", d)
                putInt("today_calls", 0)
                putInt("today_failed", 0)
                putLong("today_prompt", 0L)
                putLong("today_completion", 0L)
                putLong("today_total", 0L)
            }
        }
        return AiUsageSummary(
            day = d,
            todayCalls = if (sameDay) sp.getInt("today_calls", 0) else 0,
            todayFailedCalls = if (sameDay) sp.getInt("today_failed", 0) else 0,
            todayPromptTokens = if (sameDay) sp.getLong("today_prompt", 0L) else 0L,
            todayCompletionTokens = if (sameDay) sp.getLong("today_completion", 0L) else 0L,
            todayTotalTokens = if (sameDay) sp.getLong("today_total", 0L) else 0L,
            totalCalls = sp.getInt("total_calls", 0),
            totalFailedCalls = sp.getInt("total_failed", 0),
            totalPromptTokens = sp.getLong("total_prompt", 0L),
            totalCompletionTokens = sp.getLong("total_completion", 0L),
            totalTotalTokens = sp.getLong("total_total", 0L),
            lastScene = sp.getString("last_scene", "")!!,
            lastModel = sp.getString("last_model", "")!!,
            lastLatencyMs = sp.getLong("last_latency_ms", 0L),
            lastTotalTokens = sp.getLong("last_total_tokens", 0L),
            lastStatus = sp.getString("last_status", "")!!
        )
    }

    @Synchronized
    fun recordSuccess(
        ctx: Context,
        scene: String,
        model: String,
        promptTokens: Long,
        completionTokens: Long,
        totalTokens: Long,
        latencyMs: Long
    ) {
        val safePrompt = promptTokens.coerceAtLeast(0L)
        val safeCompletion = completionTokens.coerceAtLeast(0L)
        val safeTotal = if (totalTokens > 0L) totalTokens else (safePrompt + safeCompletion)
        val cur = read(ctx)
        val sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        sp.edit {
            putString("day", cur.day)
            putInt("today_calls", cur.todayCalls + 1)
            putLong("today_prompt", cur.todayPromptTokens + safePrompt)
            putLong("today_completion", cur.todayCompletionTokens + safeCompletion)
            putLong("today_total", cur.todayTotalTokens + safeTotal)
            putInt("total_calls", cur.totalCalls + 1)
            putLong("total_prompt", cur.totalPromptTokens + safePrompt)
            putLong("total_completion", cur.totalCompletionTokens + safeCompletion)
            putLong("total_total", cur.totalTotalTokens + safeTotal)
            putString("last_scene", scene)
            putString("last_model", model)
            putLong("last_latency_ms", latencyMs)
            putLong("last_total_tokens", safeTotal)
            putString("last_status", "成功")
        }
        state.value = read(ctx)
    }

    @Synchronized
    fun recordFailure(
        ctx: Context,
        scene: String,
        model: String,
        latencyMs: Long,
        reason: String
    ) {
        val cur = read(ctx)
        val sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        sp.edit {
            putString("day", cur.day)
            putInt("today_calls", cur.todayCalls + 1)
            putInt("today_failed", cur.todayFailedCalls + 1)
            putInt("total_calls", cur.totalCalls + 1)
            putInt("total_failed", cur.totalFailedCalls + 1)
            putString("last_scene", scene)
            putString("last_model", model)
            putLong("last_latency_ms", latencyMs)
            putLong("last_total_tokens", 0L)
            putString("last_status", "失败: ${reason.take(40)}")
        }
        state.value = read(ctx)
    }

    @Synchronized
    fun resetToday(ctx: Context) {
        val d = today()
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit {
            putString("day", d)
            putInt("today_calls", 0)
            putInt("today_failed", 0)
            putLong("today_prompt", 0L)
            putLong("today_completion", 0L)
            putLong("today_total", 0L)
        }
        state.value = read(ctx)
    }

    @Synchronized
    fun resetAll(ctx: Context) {
        val d = today()
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit {
            clear()
            putString("day", d)
        }
        state.value = read(ctx)
    }
}
