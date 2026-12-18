package com.antforest.auto

internal object GameLabels {
    private val rainStarts = setOf("开始拯救绿色能量", "立即开启", "再来一次", "再来一场", "去拯救", "开始游戏", "开启能量雨", "去开启")
    private val invites = listOf("送好友", "去赠送", "邀请好友", "送给好友")
    private val timer = Regex("""00[:：](0[1-9]|[1-5]\d)(?!\d)""")
    private val count = Regex("""[×xX✕]\s*(\d+)""")

    fun rainStart(label: String) = label.trim().trimEnd('!', '！') in rainStarts
    fun rainInvite(label: String) = invites.any { label.trim().startsWith(it) }

    fun sendButton(label: String) = label.trim() in setOf("送TA机会", "送机会", "赠送", "赠送机会", "邀请")

    fun moleSeconds(labels: List<String>): Int? {
        if ("剩余时间" !in labels.joinToString("").filterNot(Char::isWhitespace)) return null
        val text = labels.joinToString("|") { it.filterNot(Char::isWhitespace) }
        return timer.find(text)?.groupValues?.get(1)?.toInt()
    }

    fun moleRunning(labels: List<String>) = moleSeconds(labels) != null

    fun steps(labels: List<String>): Int? = labels.flatMap { text ->
        count.findAll(text).map { it.groupValues[1].toIntOrNull() }
    }.filterNotNull().distinct().singleOrNull()
}

// OCR 偶尔漏读角标。只在确认步数减少时重置重试次数。
internal class PatrolProgress {
    private var last: Int? = null
    private var attempts = 0

    fun canRoll(steps: Int?): Boolean {
        if (steps == 0) return false
        if (steps != null) {
            val previous = last
            if (previous == null || steps < previous) {
                if (previous != null) attempts = 0
                last = steps
            }
        }
        return ++attempts <= 3
    }
}
