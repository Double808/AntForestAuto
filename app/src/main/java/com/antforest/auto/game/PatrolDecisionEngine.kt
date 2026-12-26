package com.antforest.auto.game

/**
 * 保护地巡护事件弹窗决策引擎与步数停滞检测器（纯领域逻辑，无 Android 依赖）。
 */
object PatrolDecisionEngine {
    private val moreStepsHints = listOf(
        "可得1次巡护机会", "更多巡护步数", "兑巡护机会", "今日巡护次数已用完", "已无巡护机会", "获取巡护机会", "获得巡护机会"
    )
    private val freeClaimLabels = setOf("领取", "立即领取", "去领取", "兑换", "立即兑换")
    private val stepRedeemLabels = setOf("去兑换", "兑换步数")
    private val moreStepsJumpLabels = listOf("去完成", "去看看", "逛一逛", "去逛逛", "去浏览", "继续看", "去观看")
    private val patrolSafeActions = listOf(
        "暂不设置",
        "暂存道具", "放弃道具",
        "追寻踪迹", "跳过", "继续前进", "继续探索",
        "开心收下", "收下拼图", "收下能量", "收下奖励",
        "领取奖励", "立即领取", "领取", "收下",
        "我知道了", "知道了", "好的", "确定", "太棒了"
    )

    fun isMoreStepsDialog(texts: List<String>): Boolean =
        texts.any { t -> moreStepsHints.any { t.contains(it) } }

    data class PatrolButton(val label: String, val index: Int)

    sealed class PatrolDialogDecision {
        /** 直接在弹窗上点击「继续巡护 ×N」触发下一次巡护。 */
        data class ContinuePatrol(val buttonIndex: Int, val stepsLeft: Int?) : PatrolDialogDecision()

        /** 点击弹窗内的安全操作按钮（关闭/跳过/暂不设置/追寻踪迹/暂存道具/领免费步数等）。 */
        data class ClickAction(val buttonIndex: Int, val reason: String) : PatrolDialogDecision()

        /** 在「更多巡护步数」弹窗中点击跳转型任务（停留等待后返回领取巡护机会）。 */
        data class JumpForMoreSteps(
            val buttonIndex: Int,
            val label: String,
            val closeButtonIndex: Int?
        ) : PatrolDialogDecision()

        /** 确认步数已用完（如「继续巡护 ×0」或「更多巡护步数」无免费可领项），可选先点关闭按钮。 */
        data class Exhausted(val closeButtonIndex: Int?) : PatrolDialogDecision()
    }

    /** 根据保护地 AlertDialog 内的文案与可点击按钮，决定下一步操作。 */
    fun decideDialog(
        texts: List<String>,
        buttons: List<PatrolButton>,
        allowMoreStepsJump: Boolean = false,
        allowStepRedeem: Boolean = true,
        skipButtonIndices: Set<Int> = emptySet()
    ): PatrolDialogDecision? {
        val normButtons = buttons.map { it.copy(label = it.label.trim()) }.filter { it.label.isNotEmpty() }
        val closeBtn = normButtons.lastOrNull { it.label == "关闭" }

        // 1) 「更多巡护步数」或无机会提示面板：优先领取免费步数 → 步数兑换 → 跳转任务领步数
        if (isMoreStepsDialog(texts)) {
            val claim = normButtons.firstOrNull {
                it.index !in skipButtonIndices && it.label in freeClaimLabels
            }
            if (claim != null) {
                return PatrolDialogDecision.ClickAction(claim.index, "领取步数:${claim.label}")
            }
            if (allowStepRedeem) {
                val redeem = normButtons.firstOrNull {
                    it.index !in skipButtonIndices && it.label in stepRedeemLabels
                }
                if (redeem != null) {
                    return PatrolDialogDecision.ClickAction(redeem.index, "兑换步数:${redeem.label}")
                }
            }
            if (allowMoreStepsJump) {
                for (kw in moreStepsJumpLabels) {
                    val jumpBtn = normButtons.firstOrNull {
                        it.index !in skipButtonIndices && it.label == kw
                    }
                    if (jumpBtn != null) {
                        return PatrolDialogDecision.JumpForMoreSteps(jumpBtn.index, jumpBtn.label, closeBtn?.index)
                    }
                }
            }
            return PatrolDialogDecision.Exhausted(closeBtn?.index)
        }

        // 2) 「继续巡护 ×N」按钮：N==0 说明步数已用完；N>0 可直接连点巡护；无次数角标的纯「继续巡护」仅推进弹窗不计消耗
        val contBtn = normButtons.firstOrNull { it.label.startsWith("继续巡护") }
        if (contBtn != null) {
            val left = GameLabels.steps(listOf(contBtn.label))
            if (left == 0) {
                return PatrolDialogDecision.Exhausted(closeBtn?.index)
            }
            if (left == null) {
                return PatrolDialogDecision.ClickAction(contBtn.index, "继续巡护")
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

/** OCR 偶尔漏读角标。步数变化（减少、领新步数增加、或首次确认读数）时重置重试计数。 */
class PatrolProgress {
    private var last: Int? = null
    private var attempts = 0

    fun reset() {
        last = null
        attempts = 0
    }

    fun canRoll(steps: Int?): Boolean {
        if (steps == 0) return false
        if (steps != null) {
            val previous = last
            if (previous == null || steps != previous) {
                attempts = 0
                last = steps
            }
        }
        return ++attempts <= 3
    }
}
