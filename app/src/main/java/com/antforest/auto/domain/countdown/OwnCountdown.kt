package com.antforest.auto.domain.countdown

import com.antforest.auto.data.CountdownEntry
import com.antforest.auto.vision.OcrTextBox
import com.antforest.auto.vision.SkyRoiFilter
import kotlin.math.abs

/**
 * 自己森林能量球倒计时解析、双行模糊配对、队列合并与提前唤醒时间计算（纯领域逻辑）。
 */
object OwnCountdown {
    const val OWN_LEAD_MS = 15_000L

    private val clock = Regex("""(?<!\d)(?:(\d{1,2}):)?(\d{1,2}):([0-5]\d)(?!\d)""")
    private val units = Regex("""(?:(\d{1,2})小时)?(?:(\d{1,3})分(?:钟)?)?(?:(\d{1,2})秒)?""")
    private val compactMmSs = Regex("""^(\d{2})([0-5]\d)$""")
    private val hintLabels = setOf("还剩", "剩余", "可收取", "可收", "距离成熟", "距成熟")
    private val ownOverlayKeywords = listOf("我的活力值", "限时挑战", "稍等片刻", "日挑战", "去兑换", "去兌換")

    fun isHintLabel(text: String): Boolean =
        text.filterNot(Char::isWhitespace) in hintLabels

    fun hasBlockingOverlay(ocrTexts: List<String>): Boolean {
        val summary = ocrTexts.joinToString(" | ")
        return ownOverlayKeywords.any { summary.contains(it) }
    }

    /**
     * 当上一行 OCR 明确是「还剩 / 可收取」标签时，对紧邻下行的模糊时间串做容错解析：
     * 兼容 ML Kit 常见误识（O→0, I/l→1, .→:, 丢失冒号如 O602 → 06:02）。
     */
    fun durationAfterHint(text: String): Long? {
        duration(text)?.let { return it }
        val raw = text.filterNot(Char::isWhitespace)
        if (raw.isEmpty() || raw.contains("天") || raw.contains("过期") ||
            raw.endsWith("g", ignoreCase = true) || raw.endsWith("次")
        ) {
            return null
        }
        val normalized = buildString(raw.length) {
            for (ch in raw) {
                append(
                    when (ch) {
                        'O', 'o', 'D', 'Q' -> '0'
                        'I', 'l', '|' -> '1'
                        'S' -> '5'
                        'B' -> '8'
                        '.', '·', ';', '\'', '：' -> ':'
                        else -> ch
                    }
                )
            }
        }
        duration(normalized)?.let { return it }
        val m = compactMmSs.matchEntire(normalized) ?: return null
        val min = m.groupValues[1].toLongOrNull() ?: return null
        val sec = m.groupValues[2].toLongOrNull() ?: return null
        if (min !in 0..59 || sec !in 0..59) return null
        return ((min * 60 + sec) * 1000L).takeIf { it >= 1000L }
    }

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
            if (seconds < 60 && minutes < 60) {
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

    /**
     * 从自己森林天空区 OCR 结果中提取全部自己能量球倒计时：
     * 1) 过滤右上角 1t 徽章与左上角个人信息/限时挑战气泡
     * 2) 先提取单行完整倒计时
     * 3) 再对未消费的「还剩/可收取」标签配对紧邻下行的模糊时间串
     */
    fun extractFromSkyOcr(
        items: List<OcrTextBox>,
        screenWidth: Int,
        screenHeight: Int,
        capturedAt: Long
    ): List<CountdownEntry> {
        val validItems = items.filter { item ->
            !SkyRoiFilter.isExcludedBadge(
                x = item.bounds.exactCenterX(),
                y = item.bounds.exactCenterY(),
                screenWidth = screenWidth,
                screenHeight = screenHeight
            )
        }
        val own = mutableListOf<CountdownEntry>()
        val consumed = mutableSetOf<OcrTextBox>()
        for (item in validItems) {
            val dur = duration(item.text)
            if (dur != null) {
                own += CountdownEntry("自己", capturedAt + dur, item.text, capturedAt, own = true)
                consumed += item
            }
        }
        for (hint in validItems) {
            if (hint in consumed || !isHintLabel(hint.text)) continue
            val below = validItems
                .filter { other ->
                    other !== hint &&
                        other !in consumed &&
                        abs(other.bounds.exactCenterX() - hint.bounds.exactCenterX()) < screenWidth * 0.085f &&
                        (other.bounds.top - hint.bounds.bottom) in -15..(screenHeight * 45 / 1000)
                }
                .minByOrNull { abs(it.bounds.top - hint.bounds.bottom) } ?: continue
            val dur = durationAfterHint(below.text) ?: continue
            own += CountdownEntry("自己", capturedAt + dur, "${hint.text}${below.text}", capturedAt, own = true)
            consumed += hint
            consumed += below
        }
        return own
    }

    fun merge(existing: List<CountdownEntry>, incoming: List<CountdownEntry>, now: Long): List<CountdownEntry> {
        val own = mutableListOf<CountdownEntry>()
        val friends = linkedMapOf<String, CountdownEntry>()
        for (entry in existing + incoming) {
            if (entry.own) {
                if (entry.matureAtMillis > now - 600_000 &&
                    own.none { abs(it.matureAtMillis - entry.matureAtMillis) <= 3000 }
                ) {
                    own.add(entry)
                }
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
