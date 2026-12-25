package com.antforest.auto.domain.countdown

import com.antforest.auto.data.CountdownEntry
import com.antforest.auto.vision.OcrTextBox
import kotlin.math.abs

/**
 * 好友森林树冠倒计时 & 好友排行榜倒计时纯解析器（与 Android 运行时解耦）。
 */
object FriendCountdownParser {

    private val hourMinRegex = Regex("(\\d+)\\s*小时\\s*(\\d+)?\\s*分?")
    private val minRegex = Regex("(\\d+)\\s*(?:分钟|分|’|')")
    private val mmSsRegex = Regex("(\\d{1,2})\\s*[:：]\\s*(\\d{2})")
    private val secRegex = Regex("(\\d+)\\s*秒")

    fun parseCountdownMillis(text: String): Long? {
        val clean = text.replace(" ", "")
        if (clean.contains("过期") || clean.contains("天")) return null
        // 优先匹配 "还剩 18:36" 或 "03:45"（忽略 3 段式的 HH:MM:SS 长倒计时如 17:35:54）
        if (clean.count { it == ':' || it == '：' } == 1) {
            mmSsRegex.find(clean)?.let { m ->
                val min = m.groupValues[1].toLongOrNull() ?: return null
                val sec = m.groupValues[2].toLongOrNull() ?: return null
                if (min in 0..90 && sec in 0..59 && (min > 0 || sec >= 5)) {
                    return (min * 60 + sec) * 1000L
                }
            }
        }
        hourMinRegex.find(clean)?.let { m ->
            val h = m.groupValues[1].toLongOrNull() ?: return null
            val min = m.groupValues[2].toLongOrNull() ?: 0L
            if (h in 0..24 && min in 0..59) return (h * 60 + min) * 60_000L
        }
        minRegex.find(clean)?.let { m ->
            val min = m.groupValues[1].toLongOrNull() ?: return null
            if (min in 1..600) return min * 60_000L
        }
        secRegex.find(clean)?.let { m ->
            val sec = m.groupValues[1].toLongOrNull() ?: return null
            if (sec in 5..180) return sec * 1000L
        }
        return null
    }

    /** 从好友树冠天空区 OCR 中挑选最早成熟的一颗倒计时球。 */
    fun extractTreeEarliestCountdown(
        friendName: String,
        skyItems: List<OcrTextBox>,
        now: Long
    ): CountdownEntry? {
        val entries = skyItems.mapNotNull { item ->
            if (!item.text.contains("还剩") && !item.text.contains(":") && !item.text.contains("：")) {
                return@mapNotNull null
            }
            val ms = parseCountdownMillis(item.text) ?: return@mapNotNull null
            CountdownEntry(
                friendName = friendName,
                matureAtMillis = now + ms,
                rawText = item.text,
                scannedAtMillis = now
            )
        }
        return entries.minByOrNull { it.matureAtMillis }
    }

    /** 从好友排行榜单页 OCR 中解析倒计时并向左关联同一行的好友昵称。 */
    fun extractLeaderboardPageCountdowns(
        items: List<OcrTextBox>,
        screenWidth: Float,
        page: Int,
        now: Long
    ): List<CountdownEntry> {
        val found = ArrayList<CountdownEntry>()
        for (item in items) {
            val ms = parseCountdownMillis(item.text) ?: continue
            val cy = item.bounds.exactCenterY()
            val nameItem = items
                .filter { other ->
                    other !== item &&
                        abs(other.bounds.exactCenterY() - cy) < 55f &&
                        other.bounds.left < item.bounds.left &&
                        other.bounds.left > screenWidth * 0.15f &&
                        other.bounds.left < screenWidth * 0.65f &&
                        !other.text.endsWith("g") &&
                        !other.text.endsWith("kg") &&
                        !other.text.contains("证书") &&
                        other.text.length in 1..16
                }
                .minByOrNull { abs(it.bounds.exactCenterY() - cy) }

            val friendName = nameItem?.text ?: "好友@${page}_${cy.toInt()}"
            found += CountdownEntry(
                friendName = friendName,
                matureAtMillis = now + ms,
                rawText = item.text,
                scannedAtMillis = now
            )
        }
        return found
    }
}
