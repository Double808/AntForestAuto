package com.antforest.auto.alipay

/**
 * 账号重登与安全验证熔断纯策略（与无障碍节点操作解耦，支持完整分支单元测试）。
 */
object AuthPolicy {
    enum class Decision {
        CONTINUE,
        RELOGIN,
        SKIP_YIELD_TO_MAIN_PHONE,
        ABORT_VERIFY
    }

    private val trustLoginLabels = setOf("进入支付宝", "一键登录", "本机号码一键登录")
    private val loginSubmitLabels = setOf("登录", "登 录", "同意并登录")

    fun decide(
        state: PageState,
        inVerifyCooldown: Boolean,
        allowReloginInWindow: Boolean = true,
        forceRelogin: Boolean = false
    ): Decision {
        if (state == PageState.VERIFY) return Decision.ABORT_VERIFY
        if (forceRelogin && (state == PageState.KICKED || state == PageState.LOGIN)) {
            return Decision.RELOGIN
        }
        return when (state) {
            PageState.KICKED, PageState.LOGIN -> when {
                inVerifyCooldown -> Decision.ABORT_VERIFY
                allowReloginInWindow -> Decision.RELOGIN
                else -> Decision.SKIP_YIELD_TO_MAIN_PHONE
            }
            else -> Decision.CONTINUE
        }
    }

    fun isTrustOneTapLabel(text: String): Boolean = text.trim() in trustLoginLabels

    enum class TrustAction { TAP, WAIT, FALLBACK }

    // 一键登录提交后按钮可能暂时消失，页面仍带有登录文案。
    fun trustAction(buttonReady: Boolean, attempts: Int, stepsSinceTap: Int): TrustAction = when {
        attempts == 0 -> if (buttonReady) TrustAction.TAP else TrustAction.FALLBACK
        stepsSinceTap < 3 -> TrustAction.WAIT
        buttonReady && attempts == 1 -> TrustAction.TAP
        !buttonReady && stepsSinceTap < 5 -> TrustAction.WAIT
        else -> TrustAction.FALLBACK
    }

    fun isKickedConfirmLabel(text: String): Boolean =
        text.contains("重新登录") || text.contains("去登录") || text == "确定"

    fun isSwitchPasswordMethodLabel(text: String): Boolean =
        text.contains("密码登录") || text.contains("换个方式") || text.contains("其他登录方式")

    fun isLoginSubmitLabel(text: String): Boolean = text.trim() in loginSubmitLabels

    /** 一键登录后若离开支付宝，在第 2 次和第 5 次轮询时重新发送蚂蚁森林 Scheme 确认登录态。 */
    fun shouldRelaunchSchemeDuringTrustTransition(notAlipayStreak: Int): Boolean =
        notAlipayStreak == 2 || notAlipayStreak == 5
}
