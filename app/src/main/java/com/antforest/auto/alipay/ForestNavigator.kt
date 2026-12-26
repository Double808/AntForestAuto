package com.antforest.auto.alipay

import android.content.Context
import com.antforest.auto.AutoService
import com.antforest.auto.WakeActivity
import com.antforest.auto.ai.AiVisionAssistant
import com.antforest.auto.core.AppLog
import com.antforest.auto.core.Human
import kotlinx.coroutines.delay

data class ForestOpenResult(
    val entered: Boolean,
    val texts: List<String>
)

/**
 * 蚂蚁森林导航与页面守护：
 * - 通过透明前台跳板 [WakeActivity] 发送 Scheme 直达蚂蚁森林
 * - 处理支付宝白屏启动页自愈重试、掉线自动重登、顶部标题读取与 MIUI 跳转淘宝拦截恢复
 */
object ForestNavigator {
    private const val MIUI_SECURITY_PKG = "com.miui.securitycenter"

    /** 读取顶部导航栏标题（如 "蚂蚁森林" 或 "李壮壮的蚂蚁森林"）。 */
    fun readPageTitle(svc: AutoService): String {
        val node = svc.findNode(AlipayPage.PKG) { n ->
            n.viewIdResourceName?.endsWith(":id/textView_title") == true &&
                !n.text.isNullOrBlank()
        }
        return node?.first?.text?.toString()?.trim() ?: ""
    }

    /** 拦截 MIUI 安全中心「支付宝想要打开淘宝」提示并返回森林。 */
    suspend fun dismissTaobaoPrompt(svc: AutoService): Boolean {
        if (svc.activePackage() != MIUI_SECURITY_PKG) return false
        val prompt = svc.collectTexts(MIUI_SECURITY_PKG).any {
            it.filterNot(Char::isWhitespace).contains("支付宝想要打开淘宝")
        }
        if (!prompt || svc.activePackage() != MIUI_SECURITY_PKG) return false
        AppLog.w("检测到支付宝跳转淘宝提示，返回森林")
        svc.back()
        Human.sleep(900, 1200)
        return svc.activePackage() == AlipayPage.PKG
    }

    /** 打开自己蚂蚁森林主页，自动处理掉线重登 / 主力机避让 / 验证熔断。 */
    suspend fun openOwnForest(
        ctx: Context,
        svc: AutoService,
        forceRelogin: Boolean = false,
        onFailureDump: (suspend (tag: String) -> Unit)? = null
    ): ForestOpenResult {
        ctx.startActivity(WakeActivity.intent(ctx, AlipayPage.FOREST_SCHEME))
        AppLog.i("已通过前台跳板发送 Scheme 直达蚂蚁森林")

        val tLaunch = System.currentTimeMillis()
        var state = PageState.NOT_ALIPAY
        var last: PageState? = null
        var texts: List<String> = emptyList()
        var splashRetried = false
        var alipayOtherRetried = false
        var homeIconTapped = false
        var aiRecovered = false
        var postAiSchemeRetried = false

        while (System.currentTimeMillis() - tLaunch < 26_000L) {
            delay(800)
            val pkg = svc.activePackage()
            texts = svc.collectTexts(AlipayPage.PKG)
            state = AlipayPage.classify(pkg, texts)
            if (state != last) {
                AppLog.i("页面: +${System.currentTimeMillis() - tLaunch}ms pkg=$pkg state=$state 文字数=${texts.size}")
                last = state
            }
            if (state == PageState.FOREST || state == PageState.KICKED ||
                state == PageState.LOGIN || state == PageState.VERIFY
            ) break
            // 若 AI 恢复动作关闭小游戏后退回桌面，立即补发一次 Scheme 直达森林
            if (aiRecovered && !postAiSchemeRetried && state == PageState.NOT_ALIPAY) {
                postAiSchemeRetried = true
                AppLog.i("AI 恢复后退回桌面，立即补发 Scheme 直达蚂蚁森林")
                ctx.startActivity(WakeActivity.intent(ctx, AlipayPage.FOREST_SCHEME))
                continue
            }
            val elapsed = System.currentTimeMillis() - tLaunch
            // 支付宝偶发卡在纯白启动页 (state=ALIPAY_OTHER, texts=0)，10s 后回桌面重发一次 Scheme 自愈
            if (!splashRetried && state == PageState.ALIPAY_OTHER && texts.isEmpty() && elapsed >= 10_000L) {
                splashRetried = true
                AppLog.w("支付宝疑似卡在启动页 (texts=0)，回桌面重新直达蚂蚁森林")
                svc.home()
                delay(700)
                ctx.startActivity(WakeActivity.intent(ctx, AlipayPage.FOREST_SCHEME))
            } else if (!alipayOtherRetried && state == PageState.ALIPAY_OTHER && texts.isNotEmpty() && elapsed >= 6_000L) {
                // 从子小程序（如保护地）发 Scheme 时支付宝可能先退回主首页，6s 未进森林则补发一次 Scheme
                alipayOtherRetried = true
                AppLog.w("停留在支付宝非森林页 (文字数=${texts.size})，补发一次 Scheme 直达蚂蚁森林")
                ctx.startActivity(WakeActivity.intent(ctx, AlipayPage.FOREST_SCHEME))
            } else if (!homeIconTapped && state == PageState.ALIPAY_OTHER && elapsed >= 14_000L) {
                val entry = svc.findNode(AlipayPage.PKG) { n ->
                    n.text?.toString()?.trim() == AlipayPage.OWN_FOREST_TITLE && n.isVisibleToUser
                }
                if (entry != null && entry.second.width() > 30 && entry.second.top > 300) {
                    homeIconTapped = true
                    AppLog.w("支付宝首页识别到「蚂蚁森林」入口，直接点击进入 @ ${entry.second.toShortString()}")
                    Human.tapRect(svc, entry.second)
                } else if (!aiRecovered && AiVisionAssistant.isEnabledAndReady(ctx)) {
                    aiRecovered = true
                    val decision = AiVisionAssistant.recoverScreen(ctx, svc, "关闭遮挡弹窗或点击入口，进入支付宝「蚂蚁森林」主页")
                    if (decision != null) {
                        delay(900)
                        val afterState = AlipayPage.classify(svc.activePackage(), svc.collectTexts(AlipayPage.PKG))
                        if (afterState != PageState.FOREST && !postAiSchemeRetried) {
                            postAiSchemeRetried = true
                            AppLog.i("AI 恢复动作后 (state=$afterState)，补发 Scheme 直达蚂蚁森林")
                            ctx.startActivity(WakeActivity.intent(ctx, AlipayPage.FOREST_SCHEME))
                        }
                    }
                }
            }
        }

        if (state == PageState.KICKED || state == PageState.LOGIN || state == PageState.VERIFY) {
            when (AuthGuard.decide(ctx, state, forceRelogin = forceRelogin)) {
                AuthPolicy.Decision.RELOGIN -> {
                    val ok = AuthGuard.attemptRelogin(ctx, svc)
                    if (!ok) return ForestOpenResult(false, emptyList())
                    ctx.startActivity(WakeActivity.intent(ctx, AlipayPage.FOREST_SCHEME))
                    val t2 = System.currentTimeMillis()
                    var reloginRetried = false
                    while (System.currentTimeMillis() - t2 < 18_000L) {
                        delay(800)
                        texts = svc.collectTexts(AlipayPage.PKG)
                        state = AlipayPage.classify(svc.activePackage(), texts)
                        if (state == PageState.FOREST || state == PageState.VERIFY) break
                        if (!reloginRetried && state == PageState.ALIPAY_OTHER && System.currentTimeMillis() - t2 >= 7_000L) {
                            reloginRetried = true
                            AppLog.w("重登后仍停留在支付宝非森林页，补发一次 Scheme 直达蚂蚁森林")
                            ctx.startActivity(WakeActivity.intent(ctx, AlipayPage.FOREST_SCHEME))
                        }
                    }
                }
                AuthPolicy.Decision.SKIP_YIELD_TO_MAIN_PHONE -> {
                    AppLog.i("当前不在安全重登窗口，让位主力机，本次跳过")
                    return ForestOpenResult(false, emptyList())
                }
                AuthPolicy.Decision.ABORT_VERIFY -> {
                    AppLog.w("安全验证熔断，本次跳过")
                    return ForestOpenResult(false, emptyList())
                }
                AuthPolicy.Decision.CONTINUE -> Unit
            }
        }

        if (state != PageState.FOREST) {
            AppLog.w("未能进入蚂蚁森林 (state=$state)")
            onFailureDump?.invoke("open_fail_${state.name.lowercase()}")
            return ForestOpenResult(false, texts)
        }

        // 等 Canvas 能量球动画落稳
        Human.sleep(1800, 2400)
        texts = svc.collectTexts(AlipayPage.PKG)
        return ForestOpenResult(true, texts)
    }
}
