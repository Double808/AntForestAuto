package com.antforest.auto.game

/**
 * 能量雨、打地鼠与巡护剩余次数文案匹配纯工具。
 */
object GameLabels {
    private val rainStarts = setOf(
        "开始拯救绿色能量", "立即开启", "再来一次", "再来一场",
        "去拯救", "开始游戏", "开启能量雨", "去开启"
    )
    private val invites = listOf("送好友", "去赠送", "邀请好友", "送给好友")
    private val sendLabels = setOf("送TA机会", "送机会", "赠送", "赠送机会", "邀请")
    private val moleStartLabels = setOf(
        "开始收能量", "开始游戏", "立即开始", "开始打地鼠", "开始挑战", "再来一次"
    )
    private val timer = Regex("""00[:：](0[1-9]|[1-5]\d)(?!\d)""")
    private val count = Regex("""[×xX✕]\s*(\d+|[Oo])(?![\dA-Za-z])""")
    private val badgeCount = Regex("""[×xX✕*%&+÷·.]\s*(\d{1,2}|[Oo])(?![\dA-Za-z])""")
    private val bareBadgeCount = Regex("""^(\d{1,2}|[Oo])$""")

    fun rainStart(label: String): Boolean = label.trim().trimEnd('!', '！') in rainStarts
    fun rainInvite(label: String): Boolean = invites.any { label.trim().startsWith(it) }
    fun sendButton(label: String): Boolean = label.trim() in sendLabels
    fun moleStart(label: String): Boolean = label.trim() in moleStartLabels

    fun moleSeconds(labels: List<String>): Int? {
        if ("剩余时间" !in labels.joinToString("").filterNot(Char::isWhitespace)) return null
        val text = labels.joinToString("|") { it.filterNot(Char::isWhitespace) }
        return timer.find(text)?.groupValues?.get(1)?.toInt()
    }

    fun moleRunning(labels: List<String>): Boolean = moleSeconds(labels) != null

    fun steps(labels: List<String>): Int? = extractSteps(labels, count)

    /**
     * 专用于 GO 按钮右上角红色步数角标紧致 ROI 的解析：
     * ML Kit 常将红底小字「×2」误识别为「%2」「&2」「*2」「2)」或丢失乘号仅留数字「2」。
     */
    fun badgeSteps(labels: List<String>): Int? {
        steps(labels)?.let { return it }
        extractSteps(labels, badgeCount)?.let { return it }
        return labels.map { raw ->
            raw.trim().trim { ch -> !ch.isLetterOrDigit() }
        }.filter { it.isNotEmpty() }
            .mapNotNull { text ->
                val m = bareBadgeCount.matchEntire(text) ?: return@mapNotNull null
                val raw = m.groupValues[1]
                if (raw.equals("o", ignoreCase = true)) 0 else raw.toIntOrNull()
            }
            .distinct()
            .singleOrNull()
    }

    private fun extractSteps(labels: List<String>, regex: Regex): Int? = labels.flatMap { text ->
        regex.findAll(text).map { m ->
            val raw = m.groupValues[1]
            if (raw.equals("o", ignoreCase = true)) 0 else raw.toIntOrNull()
        }
    }.filterNotNull().distinct().singleOrNull()
}
