package com.antforest.auto

internal object GameLabels {
    private val rainStarts = setOf("开始拯救绿色能量", "立即开启", "再来一次", "再来一场", "去拯救", "开始游戏", "开启能量雨", "去开启")
    private val invites = listOf("送好友", "去赠送", "邀请好友", "送给好友")
    private val timer = Regex("""00[:：](0[1-9]|[1-5]\d)(?!\d)""")
    private val count = Regex("""[×xX✕]\s*(\d+|[Oo])(?![\dA-Za-z])""")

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
        count.findAll(text).map { m ->
            val raw = m.groupValues[1]
            if (raw.equals("o", ignoreCase = true)) 0 else raw.toIntOrNull()
        }
    }.filterNotNull().distinct().singleOrNull()

    private val moreStepsHints = listOf("可得1次巡护机会", "更多巡护步数", "兑巡护机会", "今日巡护次数已用完", "已无巡护机会")
    private val freeClaimLabels = setOf("领取", "立即领取", "去领取", "兑换", "立即兑换")
    private val patrolSafeActions = listOf(
        "暂不设置",
        "暂存道具", "放弃道具",
        "追寻踪迹", "跳过", "继续前进", "继续探索",
        "开心收下", "收下拼图", "收下能量", "收下奖励",
        "领取奖励", "立即领取", "领取", "收下",
        "我知道了", "知道了", "好的", "确定", "太棒了"
    )

    data class PatrolButton(val label: String, val index: Int)

    sealed class PatrolDialogDecision {
        /** 直接在弹窗上点击「继续巡护 ×N」触发下一次巡护。 */
        data class ContinuePatrol(val buttonIndex: Int, val stepsLeft: Int?) : PatrolDialogDecision()
        /** 点击弹窗内的安全操作按钮（关闭/跳过/暂不设置/追寻踪迹/领免费步数等）。 */
        data class ClickAction(val buttonIndex: Int, val reason: String) : PatrolDialogDecision()
        /** 确认步数已用完（如「继续巡护 ×0」或「更多巡护步数」无免费可领项），可选先点关闭按钮。 */
        data class Exhausted(val closeButtonIndex: Int?) : PatrolDialogDecision()
    }

    /** 根据保护地 AlertDialog 内的文案与可点击按钮，决定下一步操作。 */
    fun decidePatrolDialog(texts: List<String>, buttons: List<PatrolButton>): PatrolDialogDecision? {
        val normButtons = buttons.map { it.copy(label = it.label.trim()) }.filter { it.label.isNotEmpty() }
        val closeBtn = normButtons.lastOrNull { it.label == "关闭" }

        // 1) 「更多巡护步数」或无机会提示面板：优先领取免费的步数兑换，否则确认步数已用完
        if (texts.any { t -> moreStepsHints.any { t.contains(it) } }) {
            val claim = normButtons.firstOrNull { it.label in freeClaimLabels }
            if (claim != null) {
                return PatrolDialogDecision.ClickAction(claim.index, "领取步数:${claim.label}")
            }
            return PatrolDialogDecision.Exhausted(closeBtn?.index)
        }

        // 2) 「继续巡护 ×N」按钮：N==0 说明步数已用完；N>0 可直接连点巡护
        val contBtn = normButtons.firstOrNull { it.label.startsWith("继续巡护") }
        if (contBtn != null) {
            val left = steps(listOf(contBtn.label))
            if (left == 0) {
                return PatrolDialogDecision.Exhausted(closeBtn?.index)
            }
            return PatrolDialogDecision.ContinuePatrol(contBtn.index, left)
        }

        // 3) 按优先级匹配安全弹窗按钮（绝不点「播放视频」「继续看」「去完成」「设为巡护伙伴」等）
        for (kw in patrolSafeActions) {
            val hit = normButtons.firstOrNull { it.label == kw }
            if (hit != null) {
                return PatrolDialogDecision.ClickAction(hit.index, hit.label)
            }
        }

        // 4) 未知弹窗兜底：有关闭按钮则关闭
        if (closeBtn != null) {
            return PatrolDialogDecision.ClickAction(closeBtn.index, "关闭")
        }
        return null
    }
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
