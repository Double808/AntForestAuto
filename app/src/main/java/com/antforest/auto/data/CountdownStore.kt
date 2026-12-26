package com.antforest.auto.data

import android.content.Context
import androidx.core.content.edit
import com.antforest.auto.core.AppLog
import com.antforest.auto.domain.countdown.OwnCountdown
import com.antforest.auto.schedule.Scheduler
import com.antforest.auto.task.TaskType
import com.antforest.auto.data.TimeWindow
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** 倒计时队列过滤与最近唤醒点计算纯策略。 */
internal object CountdownQueuePolicy {
    private const val FRIEND_SNIPE_HORIZON_MS = 12 * 3600_000L
    internal const val SNIPE_QUIET_START = "23:30"
    internal const val SNIPE_QUIET_END = "06:50"

    fun filterAfterConsume(
        entries: List<CountdownEntry>,
        capturedAt: Long,
        ownOnly: Boolean
    ): List<CountdownEntry> =
        entries.filter { (ownOnly && !it.own) || it.matureAtMillis > capturedAt }

    fun isInSnipeQuietWindow(epochMillis: Long, zone: ZoneId = ZoneId.systemDefault()): Boolean {
        val localTime = Instant.ofEpochMilli(epochMillis).atZone(zone).toLocalTime()
        return TimeWindow.inWindow(localTime, SNIPE_QUIET_START, SNIPE_QUIET_END)
    }

    fun computeNextSnipeWakeAt(
        entries: List<CountdownEntry>,
        now: Long,
        respectQuietHours: Boolean = true,
        zone: ZoneId = ZoneId.systemDefault()
    ): Long? =
        entries
            .filter { it.own || it.matureAtMillis - now <= FRIEND_SNIPE_HORIZON_MS }
            .map { OwnCountdown.wakeAt(it, now) }
            .filter { wakeAt -> !respectQuietHours || !isInSnipeQuietWindow(wakeAt, zone) }
            .minOrNull()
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
        val nearestHint = sorted.firstOrNull()?.let { "，最近: ${it.friendName} @ ${it.formatTime()}" } ?: ""
        AppLog.i("倒计时队列已更新: 共 ${sorted.size} 条$nearestHint")
    }

    @Synchronized
    fun consumeDue(ctx: Context, capturedAt: Long, ownOnly: Boolean = false) {
        val kept = CountdownQueuePolicy.filterAfterConsume(loadFromDisk(ctx), capturedAt, ownOnly)
        saveToDisk(ctx, kept)
        entries.value = kept
    }

    @Synchronized
    fun clear(ctx: Context) {
        saveToDisk(ctx, emptyList())
        entries.value = emptyList()
        Scheduler.cancel(ctx, TaskType.COUNTDOWN_SNIPE)
    }

    @Synchronized
    fun scheduleNextSnipe(ctx: Context): Long? {
        if (!Config.snipeEnabled(ctx)) return null
        val now = System.currentTimeMillis()
        val list = OwnCountdown.merge(loadFromDisk(ctx), emptyList(), now)
        entries.value = list
        val wakeAt = CountdownQueuePolicy.computeNextSnipeWakeAt(list, now) ?: return null
        Scheduler.scheduleOnce(ctx, wakeAt, TaskType.COUNTDOWN_SNIPE)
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
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit { putString(KEY, arr.toString()) }
    }
}
