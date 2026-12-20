package com.antforest.auto

import kotlin.math.abs

internal object OwnCountdown {
    private val clock = Regex("""(?:(\d{1,2}):)?(\d{1,2}):([0-5]\d)""")
    private val units = Regex("""(?:(\d{1,2})小时)?(?:(\d{1,3})分(?:钟)?)?(?:(\d{1,2})秒)?""")

    fun duration(text: String): Long? {
        val value = text.filterNot(Char::isWhitespace).replace('：', ':')
            .removePrefix("还剩").removePrefix("剩余").removePrefix("约")
            .removeSuffix("后可收取").removeSuffix("后可收").removeSuffix("后成熟")
        val match = clock.matchEntire(value) ?: units.matchEntire(value) ?: return null
        val (hours, minutes, seconds) = match.groupValues.drop(1).map { it.toLongOrNull() ?: 0L }
        if (seconds >= 60 || (match.groupValues[1].isNotEmpty() && minutes >= 60)) return null
        return ((hours * 3600 + minutes * 60 + seconds) * 1000).takeIf { it in 1000..86_400_000 }
    }

    fun merge(existing: List<CountdownEntry>, incoming: List<CountdownEntry>, now: Long): List<CountdownEntry> {
        val own = mutableListOf<CountdownEntry>()
        val friends = linkedMapOf<String, CountdownEntry>()
        for (entry in existing + incoming) {
            if (entry.own) {
                if (entry.matureAtMillis > now - 600_000 &&
                    own.none { abs(it.matureAtMillis - entry.matureAtMillis) <= 1500 }) own.add(entry)
            } else if (entry.matureAtMillis > now - 15_000) {
                friends[entry.friendName] = entry
            }
        }
        return (own + friends.values.sortedBy { it.matureAtMillis }.take(50)).sortedBy { it.matureAtMillis }
    }

    fun wakeAt(entry: CountdownEntry, now: Long): Long =
        if (entry.own && entry.matureAtMillis <= now) now + 60_000
        else if (entry.own) entry.matureAtMillis + 1000
        else maxOf(entry.matureAtMillis - 12_000, now + 30_000)
}
