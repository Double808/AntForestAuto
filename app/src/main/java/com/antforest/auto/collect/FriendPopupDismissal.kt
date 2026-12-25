package com.antforest.auto.collect

import android.graphics.Rect
import com.antforest.auto.AutoService
import com.antforest.auto.alipay.AlipayPage
import com.antforest.auto.core.AppLog
import com.antforest.auto.core.Human

/**
 * 好友森林页复活能量/阻塞弹窗识别与关闭处理（不激活复活，直接关掉以防卡死后续偷取）。
 */
object FriendPopupDismissal {

    private val friendRevivePopupKeywords = listOf(
        "复活能量", "激活好友", "帮好友复活", "帮TA复活", "帮TA激活",
        "立即复活", "立即激活", "去复活", "确认复活", "确认激活",
        "发消息提醒", "提醒TA收"
    )
    private val popupDismissExact = setOf(
        "取消", "暂不", "不了", "放弃", "关闭", "我知道了", "以后再说", "残忍拒绝", "关闭弹窗"
    )

    fun isRevivePopupText(text: String): Boolean =
        friendRevivePopupKeywords.any { kw -> text.contains(kw) }

    fun isExactDismissLabel(text: String): Boolean =
        text.trim() in popupDismissExact

    fun isDismissCandidate(text: String, contentDesc: String): Boolean =
        text in popupDismissExact || contentDesc in popupDismissExact || contentDesc.contains("关闭")

    /**
     * @param forceBackIfNone 为 true 时，即便控件树未命中弹窗（如纯 Canvas 弹窗）也会尝试返回关闭。
     */
    suspend fun dismissIfPresent(svc: AutoService, forceBackIfNone: Boolean = false): Boolean {
        val dm = svc.resources.displayMetrics
        val w = dm.widthPixels
        val h = dm.heightPixels
        val minPopupTop = (h * 0.15f).toInt()
        val maxPopupTop = (h * 0.85f).toInt()

        val hasAlertDialog = svc.findNode(AlipayPage.PKG) { n ->
            n.isVisibleToUser && n.className?.toString()?.endsWith("AlertDialog") == true
        } != null

        val hasReviveNode = !hasAlertDialog && svc.findNode(AlipayPage.PKG) { n ->
            if (!n.isVisibleToUser) return@findNode false
            val text = n.text?.toString()?.trim().orEmpty()
            val desc = n.contentDescription?.toString()?.trim().orEmpty()
            if (!isRevivePopupText(text) && !isRevivePopupText(desc)) return@findNode false
            val r = Rect()
            n.getBoundsInScreen(r)
            r.top in minPopupTop..maxPopupTop && r.width() > 20 && r.height() > 20
        } != null

        if (!hasAlertDialog && !hasReviveNode && !forceBackIfNone) return false

        val dismissBtn = svc.findNode(AlipayPage.PKG) { n ->
            if (!n.isVisibleToUser || !n.isClickable) return@findNode false
            val text = n.text?.toString()?.trim().orEmpty()
            val desc = n.contentDescription?.toString()?.trim().orEmpty()
            if (!isDismissCandidate(text, desc)) return@findNode false
            val r = Rect()
            n.getBoundsInScreen(r)
            r.top > minPopupTop && r.width() in 20..(w * 85 / 100) && r.height() in 20..(h * 15 / 100)
        }
        if (dismissBtn != null) {
            val label = dismissBtn.first.text?.toString()?.trim()?.ifEmpty {
                dismissBtn.first.contentDescription?.toString()?.trim()
            } ?: "关闭"
            AppLog.w("好友页检测到弹窗，点击关闭按钮 [$label] @ ${dismissBtn.second.toShortString()}")
            Human.tapRect(svc, dismissBtn.second)
            Human.sleep(650, 950)
            return true
        }

        AppLog.w("好友页检测到弹窗/阻塞 (dialog=$hasAlertDialog, revive=$hasReviveNode)，执行返回关闭")
        svc.back()
        Human.sleep(750, 1050)
        return true
    }
}
