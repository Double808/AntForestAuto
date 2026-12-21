package com.antforest.auto

import kotlin.math.abs

internal object OwnCountdown {
    internal const val OWN_LEAD_MS = 15_000L
    private val clock = Regex("""(?<!\d)(?:(\d{1,2}):)?(\d{1,2}):([0-5]\d)(?!\d)""")
    private val units = Regex("""(?:(\d{1,2})小时)?(?:(\d{1,3})分(?:钟)?)?(?:(\d{1,2})秒)?""")

    fun duration(text: String): Long? {
        val clean = text.filterNot(Char::isWhitespace).replace('：', ':')
        if (clean.isEmpty() || clean.contains("天") || clean.contains("过期")) return null
        val value = clean
            .removePrefix("距离成熟").removePrefix("距成熟")
            .removePrefix("还剩").removePrefix("剩余").removePrefix("可收取").removePrefix("可收").removePrefix("约")
            .removeSuffix("后可收取").removeSuffix("后可收").removeSuffix("后成熟")
            .removeSuffix("可收取").removeSuffix("可收")
        clock.find(value)?.let { match ->
            val hours = match.groupValues[1].toLongOrNull() ?: 0L
            val minutes = match.groupValues[2].toLongOrNull() ?: 0L
            val seconds = match.groupValues[3].toLongOrNull() ?: 0L
            if (seconds < 60 && (match.groupValues[1].isEmpty() || minutes < 60)) {
                val ms = (hours * 3600 + minutes * 60 + seconds) * 1000L
                if (ms in 1000..86_400_000L) return ms
            }
        }
        // 含冒号但不合法的时间串（如 10:62、00:00）不再回退到中文单位匹配
        if (value.contains(':')) return null
        val unitMatch = units.findAll(value).firstOrNull { it.value.isNotEmpty() } ?: return null
        val (hours, minutes, seconds) = unitMatch.groupValues.drop(1).map { it.toLongOrNull() ?: 0L }
        if (seconds >= 60 || (unitMatch.groupValues[1].isNotEmpty() && minutes >= 60)) return null
        return ((hours * 3600 + minutes * 60 + seconds) * 1000L).takeIf { it in 1000..86_400_000L }
    }

    fun merge(existing: List<CountdownEntry>, incoming: List<CountdownEntry>, now: Long): List<CountdownEntry> {
        val own = mutableListOf<CountdownEntry>()
        val friends = linkedMapOf<String, CountdownEntry>()
        for (entry in existing + incoming) {
            if (entry.own) {
                if (entry.matureAtMillis > now - 600_000 &&
                    own.none { abs(it.matureAtMillis - entry.matureAtMillis) <= 3000 }) own.add(entry)
            } else if (entry.matureAtMillis > now - 15_000) {
                friends[entry.friendName] = entry
            }
        }
        return (own + friends.values.sortedBy { it.matureAtMillis }.take(50)).sortedBy { it.matureAtMillis }
    }

    fun wakeAt(entry: CountdownEntry, now: Long): Long =
        if (entry.own && entry.matureAtMillis <= now) now + 60_000
        else if (entry.own) maxOf(entry.matureAtMillis - OWN_LEAD_MS, now + 3_000)
        else maxOf(entry.matureAtMillis - 12_000, now + 30_000)
}
