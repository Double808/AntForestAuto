package com.antforest.auto.collect

import com.antforest.auto.data.DoubleClickMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CollectPoliciesTest {

    @Test
    fun doubleClickPolicyHonorsModeAndRejectsExpiredBanner() {
        assertTrue(DoubleClickPolicy.detectActive(DoubleClickMode.ON, emptyList()))
        assertFalse(DoubleClickPolicy.detectActive(DoubleClickMode.OFF, listOf("双击卡生效中")))
        assertTrue(DoubleClickPolicy.detectActive(DoubleClickMode.AUTO, listOf("限时双击卡 剩余 04:12")))
        assertFalse(DoubleClickPolicy.detectActive(DoubleClickMode.AUTO, listOf("双击卡已过期")))

        // 只要不是 OFF，第 1 次点完「一键收」后都应二次复查按钮是否仍在
        assertTrue(DoubleClickPolicy.shouldVerifySecondOneKey(false, DoubleClickMode.AUTO))
        assertTrue(DoubleClickPolicy.shouldVerifySecondOneKey(true, DoubleClickMode.ON))
        assertFalse(DoubleClickPolicy.shouldVerifySecondOneKey(false, DoubleClickMode.OFF))
    }

    @Test
    fun friendPopupDismissalMatchesReviveKeywordsAndSafeCloseLabels() {
        assertTrue(FriendPopupDismissal.isRevivePopupText("帮好友复活能量"))
        assertTrue(FriendPopupDismissal.isRevivePopupText("发消息提醒TA收能量"))
        assertFalse(FriendPopupDismissal.isRevivePopupText("找能量"))

        assertTrue(FriendPopupDismissal.isExactDismissLabel("关闭"))
        assertTrue(FriendPopupDismissal.isExactDismissLabel("暂不"))
        assertFalse(FriendPopupDismissal.isExactDismissLabel("立即复活"))

        assertTrue(FriendPopupDismissal.isDismissCandidate("", "右上角关闭按钮"))
        assertFalse(FriendPopupDismissal.isDismissCandidate("立即激活", ""))
    }
}
