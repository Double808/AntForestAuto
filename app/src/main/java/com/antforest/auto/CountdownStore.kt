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
    val scannedAtMillis: Long,
    val own: Boolean = false
) {
    fun formatTime(): String =
        SimpleDateFormat("HH:mm:ss", Locale.CHINA).format(Date(matureAtMillis))
}

/** 自己和好友的成熟时间共用队列，旧记录默认属于好友。 */
object CountdownStore {
    private const val PREF = "countdown_queue"
    private const val KEY = "entries"

    val entries = MutableStateFlow<List<CountdownEntry>>(emptyList())

    fun init(ctx: Context) {
        entries.value = OwnCountdown.merge(loadFromDisk(ctx), emptyList(), System.currentTimeMillis())
    }

    @Synchronized
    fun upsertAll(ctx: Context, incoming: List<CountdownEntry>) {
        val sorted = OwnCountdown.merge(loadFromDisk(ctx), incoming, System.currentTimeMillis())
        saveToDisk(ctx, sorted)
        entries.value = sorted
        AppLog.i("倒计时队列已更新: 共 ${sorted.size} 条${sorted.firstOrNull()?.let { "，最近: ${it.friendName} @ ${it.formatTime()}" } ?: ""}")
    }

    @Synchronized
    fun consumeDue(ctx: Context, capturedAt: Long, ownOnly: Boolean = false) {
        val kept = loadFromDisk(ctx).filter { (ownOnly && !it.own) || it.matureAtMillis > capturedAt }
        saveToDisk(ctx, kept)
        entries.value = kept
    }

    @Synchronized
    fun clear(ctx: Context) {
        saveToDisk(ctx, emptyList())
        entries.value = emptyList()
    }

    @Synchronized
    fun scheduleNextSnipe(ctx: Context): Long? {
        if (!Config.snipeEnabled(ctx)) return null
        val now = System.currentTimeMillis()
        val list = OwnCountdown.merge(loadFromDisk(ctx), emptyList(), now)
        entries.value = list
        val wakeAt = list.filter { it.own || it.matureAtMillis - now <= 12 * 3600_000L }
            .minOfOrNull { OwnCountdown.wakeAt(it, now) } ?: return null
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
                    scannedAtMillis = o.optLong("s", 0L),
                    own = o.optBoolean("own", false)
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
                    .put("own", e.own)
            )
        }
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
    }
}
