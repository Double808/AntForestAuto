package com.antforest.auto

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class CountdownEntry(
    val friendName: String,
    val matureAtMillis: Long,
    val rawText: String,
    val scannedAtMillis: Long
) {
    fun formatTime(): String =
        SimpleDateFormat("HH:mm:ss", Locale.CHINA).format(Date(matureAtMillis))
}

/**
 * 好友能量倒计时蹲点队列：
 * - 持久化在 SharedPreferences (JSON)
 * - 自动去重、合并 90 秒内临近成熟点、清理过期条目
 * - 自动为最近一次成熟点预约精准闹钟（提前 12 秒唤醒进场）
 */
object CountdownStore {
    private const val PREF = "countdown_queue"
    private const val KEY = "entries"

    val entries = MutableStateFlow<List<CountdownEntry>>(emptyList())

    fun init(ctx: Context) {
        entries.value = loadFromDisk(ctx).filter { it.matureAtMillis > System.currentTimeMillis() - 30_000L }
    }

    @Synchronized
    fun upsertAll(ctx: Context, incoming: List<CountdownEntry>) {
        val now = System.currentTimeMillis()
        val map = loadFromDisk(ctx)
            .filter { it.matureAtMillis > now - 20_000L }
            .associateBy { it.friendName }
            .toMutableMap()

        for (e in incoming) {
            if (e.matureAtMillis <= now - 15_000L) continue
            map[e.friendName] = e
        }

        val sorted = map.values.sortedBy { it.matureAtMillis }.take(50)
        saveToDisk(ctx, sorted)
        entries.value = sorted
        AppLog.i("倒计时队列已更新: 共 ${sorted.size} 条${sorted.firstOrNull()?.let { "，最近: ${it.friendName} @ ${it.formatTime()}" } ?: ""}")
    }

    @Synchronized
    fun pruneAndGet(ctx: Context): List<CountdownEntry> {
        val now = System.currentTimeMillis()
        val kept = loadFromDisk(ctx)
            .filter { it.matureAtMillis > now - 15_000L }
            .sortedBy { it.matureAtMillis }
        saveToDisk(ctx, kept)
        entries.value = kept
        return kept
    }

    @Synchronized
    fun clear(ctx: Context) {
        saveToDisk(ctx, emptyList())
        entries.value = emptyList()
    }

    /**
     * 计算下一次蹲点唤醒时间：
     * - 合并最早一条之后 90 秒内的所有临近好友，取最早成熟时间前 12 秒唤醒
     * - 至少在当前时间 +30 秒之后，避免刚结束立刻死循环唤醒
     */
    fun scheduleNextSnipe(ctx: Context): Long? {
        if (!Config.snipeEnabled(ctx)) return null
        val list = pruneAndGet(ctx)
        val first = list.firstOrNull() ?: return null
        val now = System.currentTimeMillis()
        val wakeAt = (first.matureAtMillis - 12_000L).coerceAtLeast(now + 30_000L)
        // 只预约未来 12 小时内的倒计时
        if (wakeAt - now > 12 * 3600_000L) return null
        Scheduler.scheduleOnce(ctx, wakeAt, "countdown_snipe")
        return wakeAt
    }

    private fun loadFromDisk(ctx: Context): List<CountdownEntry> {
        val raw = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                CountdownEntry(
                    friendName = o.getString("n"),
                    matureAtMillis = o.getLong("m"),
                    rawText = o.optString("r", ""),
                    scannedAtMillis = o.optLong("s", 0L)
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun saveToDisk(ctx: Context, list: List<CountdownEntry>) {
        val arr = JSONArray()
        for (e in list) {
            arr.put(
                JSONObject()
                    .put("n", e.friendName)
                    .put("m", e.matureAtMillis)
                    .put("r", e.rawText)
                    .put("s", e.scannedAtMillis)
            )
        }
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
    }
}
