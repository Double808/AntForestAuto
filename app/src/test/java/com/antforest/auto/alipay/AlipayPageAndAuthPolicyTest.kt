package com.antforest.auto.alipay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlipayPageAndAuthPolicyTest {
    @Test
    fun trustLoginWaitsForMissingButtonAndRetriesOnlyOnce() {
        assertEquals(PageState.LOGIN, AlipayPage.classify(AlipayPage.PKG, listOf("一键登录")))
        assertEquals(PageState.VERIFY, AlipayPage.classify(AlipayPage.PKG, listOf("一键登录", "安全验证")))
        assertEquals(AuthPolicy.TrustAction.FALLBACK, AuthPolicy.trustAction(false, 0, 1))
        assertEquals(AuthPolicy.TrustAction.TAP, AuthPolicy.trustAction(true, 0, 1))
        for (step in 1..4) {
            assertEquals(AuthPolicy.TrustAction.WAIT, AuthPolicy.trustAction(false, 1, step))
        }
        assertEquals(AuthPolicy.TrustAction.WAIT, AuthPolicy.trustAction(true, 1, 2))
        assertEquals(AuthPolicy.TrustAction.TAP, AuthPolicy.trustAction(true, 1, 3))
        assertEquals(AuthPolicy.TrustAction.FALLBACK, AuthPolicy.trustAction(true, 2, 3))
        assertEquals(AuthPolicy.TrustAction.FALLBACK, AuthPolicy.trustAction(false, 1, 5))
    }

    @Test
    fun classifyRecognizesAllPageStatesWithSecurityPrecedence() {
        assertEquals(
            PageState.NOT_ALIPAY,
            AlipayPage.classify("com.miui.home", listOf("蚂蚁森林", "找能量"))
        )
        assertEquals(
            PageState.FOREST,
            AlipayPage.classify(AlipayPage.PKG, listOf("蚂蚁森林", "找能量", "森林广场"))
        )
        // 仅命中 1 个森林词不足以判定进入森林主页
        assertEquals(
            PageState.ALIPAY_OTHER,
            AlipayPage.classify(AlipayPage.PKG, listOf("蚂蚁森林"))
        )
        assertEquals(
            PageState.KICKED,
            AlipayPage.classify(AlipayPage.PKG, listOf("下线通知", "你的账号已在另一台设备登录"))
        )
        assertEquals(
            PageState.LOGIN,
            AlipayPage.classify(AlipayPage.PKG, listOf("进入支付宝", "换个方式登录"))
        )
        // VERIFY 优先级最高，防止带背景森林词的滑块弹窗被误判为正常森林页
        assertEquals(
            PageState.VERIFY,
            AlipayPage.classify(AlipayPage.PKG, listOf("蚂蚁森林", "找能量", "请完成安全验证", "拖动滑块"))
        )
    }

    @Test
    fun forestTitleHelpersDistinguishOwnAndFriendPages() {
        assertTrue(AlipayPage.isOwnForestTitle("蚂蚁森林"))
        assertFalse(AlipayPage.isOwnForestTitle("王小明的蚂蚁森林"))
        assertTrue(AlipayPage.isFriendForestTitle("王小明的蚂蚁森林"))
        assertEquals("王小明", AlipayPage.extractFriendName("王小明的蚂蚁森林", 1))
        assertEquals("好友#3", AlipayPage.extractFriendName("", 3))
    }

    @Test
    fun authPolicyDecisionsCoverVerifyCooldownWindowAndForceRelogin() {
        assertEquals(
            AuthPolicy.Decision.ABORT_VERIFY,
            AuthPolicy.decide(PageState.VERIFY, inVerifyCooldown = false, forceRelogin = true)
        )
        assertEquals(
            AuthPolicy.Decision.ABORT_VERIFY,
            AuthPolicy.decide(PageState.KICKED, inVerifyCooldown = true)
        )
        assertEquals(
            AuthPolicy.Decision.RELOGIN,
            AuthPolicy.decide(PageState.KICKED, inVerifyCooldown = true, forceRelogin = true)
        )
        assertEquals(
            AuthPolicy.Decision.RELOGIN,
            AuthPolicy.decide(PageState.LOGIN, inVerifyCooldown = false, allowReloginInWindow = true)
        )
        assertEquals(
            AuthPolicy.Decision.SKIP_YIELD_TO_MAIN_PHONE,
            AuthPolicy.decide(PageState.KICKED, inVerifyCooldown = false, allowReloginInWindow = false)
        )
        assertEquals(
            AuthPolicy.Decision.CONTINUE,
            AuthPolicy.decide(PageState.FOREST, inVerifyCooldown = false)
        )
    }

    @Test
    fun authButtonMatchersAndTrustTransitionRetrySchedule() {
        assertTrue(AuthPolicy.isTrustOneTapLabel("进入支付宝"))
        assertTrue(AuthPolicy.isTrustOneTapLabel("本机号码一键登录"))
        assertFalse(AuthPolicy.isTrustOneTapLabel("账号密码登录"))

        assertTrue(AuthPolicy.isKickedConfirmLabel("重新登录"))
        assertTrue(AuthPolicy.isLoginSubmitLabel("登 录"))
        assertTrue(AuthPolicy.isSwitchPasswordMethodLabel("换个方式登录"))

        assertFalse(AuthPolicy.shouldRelaunchSchemeDuringTrustTransition(1))
        assertTrue(AuthPolicy.shouldRelaunchSchemeDuringTrustTransition(2))
        assertTrue(AuthPolicy.shouldRelaunchSchemeDuringTrustTransition(5))
    }
}
