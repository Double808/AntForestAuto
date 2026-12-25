package com.antforest.auto.alipay

import android.content.Context
import com.antforest.auto.AutoService
import com.antforest.auto.WakeActivity
import com.antforest.auto.core.AppLog
import com.antforest.auto.core.Human
import com.antforest.auto.data.Config
import com.antforest.auto.data.CredentialStore
import java.time.LocalTime

/**
 * 账号状态守卫与自动重登无障碍执行器：
 * - 优先信任设备一键「进入支付宝」，无一键入口时回退 Keystore 密码登录
 * - 遇到滑块/人脸/短信安全验证：立刻熔断并进入 2 小时冷却期
 */
object AuthGuard {
    private const val VERIFY_COOLDOWN_MS = 2 * 3600_000L

    fun markVerifyCooldown(ctx: Context) {
        val until = System.currentTimeMillis() + VERIFY_COOLDOWN_MS
        Config.setVerifyCooldownUntil(ctx, until)
        AppLog.w("AuthGuard: 已触发安全验证熔断，2 小时内暂停自动重登")
    }

    fun isInVerifyCooldown(ctx: Context): Boolean =
        System.currentTimeMillis() < Config.verifyCooldownUntil(ctx)

    fun decide(
        ctx: Context,
        state: PageState,
        @Suppress("UNUSED_PARAMETER") now: LocalTime = LocalTime.now(),
        forceRelogin: Boolean = false
    ): AuthPolicy.Decision {
        val allowAllDay = true
        val decision = AuthPolicy.decide(
            state = state,
            inVerifyCooldown = isInVerifyCooldown(ctx),
            allowReloginInWindow = allowAllDay,
            forceRelogin = forceRelogin
        )
        if (forceRelogin && state != PageState.VERIFY) {
            AppLog.i("AuthGuard: 强制测试重登模式 (state=$state) → $decision")
        } else {
            AppLog.i("AuthGuard: state=$state 全天重登=$allowAllDay → $decision")
        }
        return decision
    }

    /**
     * 执行自动重登（优先信任设备一键「进入支付宝」，无一键入口时再回退密码登录）。
     * @return true 表示已重新登录成功，可继续拉起蚂蚁森林；false 表示失败或触发验证熔断。
     */
    suspend fun attemptRelogin(ctx: Context, svc: AutoService): Boolean {
        AppLog.i("AuthGuard: 开始执行自动重登...")
        var trustAttempts = 0
        var lastTrustStep = -1
        var notAlipayAfterTrust = 0
        repeat(8) { step ->
            val pkg = svc.activePackage()
            val texts = svc.collectTexts(AlipayPage.PKG)
            val state = AlipayPage.classify(pkg, texts)
            if (state == PageState.VERIFY) {
                markVerifyCooldown(ctx)
                return false
            }
            if (state == PageState.FOREST || (state == PageState.ALIPAY_OTHER && texts.size > 3)) {
                AppLog.i("AuthGuard: 重登成功 (state=$state)")
                return true
            }

            // 0) 最优先：信任设备一键「进入支付宝」/「一键登录」（无需输入密码）
            val trustBtn = svc.findNode(AlipayPage.PKG) { n ->
                AuthPolicy.isTrustOneTapLabel(n.text?.toString().orEmpty())
            }
            if (state == PageState.LOGIN) {
                notAlipayAfterTrust = 0
                val ready = trustBtn != null && trustBtn.first.isEnabled && trustBtn.second.width() > 40
                when (AuthPolicy.trustAction(ready, trustAttempts, step - lastTrustStep)) {
                    AuthPolicy.TrustAction.TAP -> {
                        val sent = Human.tapRect(svc, requireNotNull(trustBtn).second)
                        trustAttempts++
                        lastTrustStep = step
                        AppLog.i("AuthGuard: 一键登录第 ${trustAttempts} 次点击，手势完成=$sent")
                        Human.sleep(3200, 4500)
                        return@repeat
                    }
                    AuthPolicy.TrustAction.WAIT -> {
                        AppLog.i("AuthGuard: 一键登录后仍在登录页，继续等待 (step=${step + 1}, ready=$ready)")
                        Human.sleep(1800, 2400)
                        return@repeat
                    }
                    AuthPolicy.TrustAction.FALLBACK -> Unit
                }
            }

            // 已点过一键登录且正在过启动/过渡页；若登录完后支付宝退回桌面 (NOT_ALIPAY)，重新拉起蚂蚁森林确认登录态
            if (trustAttempts > 0 && (state == PageState.ALIPAY_OTHER || state == PageState.NOT_ALIPAY)) {
                if (state == PageState.NOT_ALIPAY) {
                    notAlipayAfterTrust++
                    if (AuthPolicy.shouldRelaunchSchemeDuringTrustTransition(notAlipayAfterTrust)) {
                        AppLog.i("AuthGuard: 一键登录后离开支付宝 (pkg=$pkg)，重新拉起蚂蚁森林确认登录态")
                        ctx.startActivity(WakeActivity.intent(ctx, AlipayPage.FOREST_SCHEME))
                        Human.sleep(2500, 3200)
                        return@repeat
                    }
                } else {
                    notAlipayAfterTrust = 0
                }
                AppLog.i("AuthGuard: 一键登录后等待页面过渡 (step=${step + 1}, pkg=$pkg, state=$state, texts=${texts.size})")
                Human.sleep(1800, 2400)
                return@repeat
            }

            // 1) 若在「已在其他设备登录」弹窗，先点「重新登录 / 去登录」
            if (state == PageState.KICKED) {
                val btn = svc.findNode(AlipayPage.PKG) { n ->
                    AuthPolicy.isKickedConfirmLabel(n.text?.toString().orEmpty())
                }
                if (btn != null && btn.second.width() > 20) {
                    AppLog.i("AuthGuard: 点击「${btn.first.text}」")
                    Human.tapRect(svc, btn.second)
                    Human.sleep(1500, 2200)
                    return@repeat
                }
            }

            // 2) 回退密码登录：需要本地已保存密码
            val pwd = CredentialStore.loadPassword(ctx)
            if (pwd.isNullOrEmpty()) {
                AppLog.w("AuthGuard: 未保存登录密码，结束重登 (state=$state, 一键尝试=$trustAttempts)")
                return false
            }

            val pwdField = svc.findNode(AlipayPage.PKG) { n ->
                val cls = n.className?.toString().orEmpty()
                val hint = (n.hintText?.toString().orEmpty()) + (n.text?.toString().orEmpty())
                cls.contains("EditText") && (n.isPassword || hint.contains("密码"))
            }

            if (pwdField == null) {
                val switchBtn = svc.findNode(AlipayPage.PKG) { n ->
                    AuthPolicy.isSwitchPasswordMethodLabel(n.text?.toString().orEmpty())
                }
                if (switchBtn != null && switchBtn.second.width() > 20) {
                    AppLog.i("AuthGuard: 切换登录方式「${switchBtn.first.text}」")
                    Human.tapRect(svc, switchBtn.second)
                    Human.sleep(1200, 1800)
                    return@repeat
                }
                AppLog.w("AuthGuard: 第 ${step + 1} 步未找到密码框或切换按钮")
                Human.sleep(1000, 1400)
                return@repeat
            }

            // 3) 写入密码（使用 ACTION_SET_TEXT，绝不打印明文）
            Human.tapRect(svc, pwdField.second)
            Human.sleep(300, 500)
            val setOk = svc.setNodeText(pwdField.first, pwd)
            AppLog.i("AuthGuard: 密码写入 setOk=$setOk")
            Human.sleep(400, 700)

            // 4) 若有未勾选协议框则勾选
            val agree = svc.findNode(AlipayPage.PKG) { n ->
                val cls = n.className?.toString().orEmpty()
                @Suppress("DEPRECATION")
                val checked = n.isChecked
                cls.contains("CheckBox") && !checked
            }
            if (agree != null && agree.second.width() > 10) {
                Human.tapRect(svc, agree.second)
                Human.sleep(300, 500)
            }

            // 5) 点击登录按钮
            val loginBtn = svc.findNode(AlipayPage.PKG) { n ->
                AuthPolicy.isLoginSubmitLabel(n.text?.toString().orEmpty()) && n.isClickable
            }
            if (loginBtn != null && loginBtn.second.width() > 40) {
                AppLog.i("AuthGuard: 点击「${loginBtn.first.text}」")
                Human.tapRect(svc, loginBtn.second)
                Human.sleep(3500, 5000)
            } else {
                AppLog.w("AuthGuard: 未找到可点击的登录按钮")
                return false
            }
        }

        val finalPkg = svc.activePackage()
        val finalTexts = svc.collectTexts(AlipayPage.PKG)
        val finalState = AlipayPage.classify(finalPkg, finalTexts)
        if (finalState == PageState.VERIFY) markVerifyCooldown(ctx)
        return finalState == PageState.FOREST || (finalState == PageState.ALIPAY_OTHER && finalTexts.size > 3)
    }
}
