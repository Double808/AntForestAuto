package com.antforest.auto

import android.content.Context
import java.time.LocalTime

enum class PageState { NOT_ALIPAY, ALIPAY_OTHER, FOREST, LOGIN, KICKED, VERIFY }

/** 支付宝页面状态识别（控件文字为主，M2 辅以 OCR）。 */
object AlipayPage {
    const val PKG = "com.eg.android.AlipayGphone"
    const val FOREST_SCHEME = "alipays://platformapi/startapp?appId=60000002"

    private val VERIFY_KW = listOf(
        "安全验证", "拖动滑块", "滑块", "人脸验证", "刷脸验证", "请完成验证", "身份验证",
        "短信验证", "图片验证", "图形验证码", "请输入验证码", "点击图中", "按顺序点击"
    )
    private val KICKED_KW = listOf("其他设备登录", "在其他设备", "被迫下线", "下线通知", "已在另一台", "登录状态已失效", "重新登录")
    private val LOGIN_KW = listOf(
        "密码登录", "验证码登录", "其他登录方式", "换个方式登录", "账号密码登录",
        "请输入密码", "登录支付宝", "开通信任登录", "进入支付宝", "管理信任设备", "欢迎注册支付宝"
    )
    private val FOREST_KW = listOf("找能量", "背包", "能量雨", "好友排行", "种树", "合种", "保护地", "蚂蚁森林", "绿色能量", "收取", "森林广场", "森林动态")

    fun classify(pkg: String?, texts: List<String>): PageState {
        if (pkg != PKG) return PageState.NOT_ALIPAY
        val all = texts.joinToString("|")
        return when {
            VERIFY_KW.any { it in all } -> PageState.VERIFY
            KICKED_KW.any { it in all } -> PageState.KICKED
            LOGIN_KW.any { it in all } -> PageState.LOGIN
            FOREST_KW.count { it in all } >= 2 -> PageState.FOREST
            else -> PageState.ALIPAY_OTHER
        }
    }
}

/**
 * 账号状态守卫（M2 完整版）：
 * - 白天窗口外被踢：直接让位主力机，绝不反踢
 * - 允许窗口内被踢：使用 Android Keystore 解密密码自动重登
 * - 遇到滑块/人脸/短信安全验证：立刻熔断并进入 2 小时冷却期
 */
object AuthGuard {
    enum class Decision { CONTINUE, RELOGIN, SKIP_YIELD_TO_MAIN_PHONE, ABORT_VERIFY }

    private const val VERIFY_COOLDOWN_MS = 2 * 3600_000L

    fun markVerifyCooldown(ctx: Context) {
        val until = System.currentTimeMillis() + VERIFY_COOLDOWN_MS
        Config.setVerifyCooldownUntil(ctx, until)
        AppLog.w("AuthGuard: 已触发安全验证熔断，2 小时内暂停自动重登")
    }

    fun isInVerifyCooldown(ctx: Context): Boolean =
        System.currentTimeMillis() < Config.verifyCooldownUntil(ctx)

    fun decide(ctx: Context, state: PageState, now: LocalTime = LocalTime.now()): Decision {
        val inWin = true
        val d = when (state) {
            PageState.VERIFY -> Decision.ABORT_VERIFY
            PageState.KICKED, PageState.LOGIN -> when {
                isInVerifyCooldown(ctx) -> Decision.ABORT_VERIFY
                inWin -> Decision.RELOGIN
                else -> Decision.SKIP_YIELD_TO_MAIN_PHONE
            }
            else -> Decision.CONTINUE
        }
        AppLog.i("AuthGuard: state=$state 全天重登=$inWin → $d")
        return d
    }

    /**
     * 执行自动重登（优先信任设备一键「进入支付宝」，无一键入口时再回退密码登录）。
     * @return true 表示已重新登录成功，可继续拉起蚂蚁森林；false 表示失败或触发验证熔断。
     */
    suspend fun attemptRelogin(ctx: Context, svc: AutoService): Boolean {
        AppLog.i("AuthGuard: 开始执行自动重登...")
        var tappedTrustLogin = false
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

            // 0) 最优先：信任设备一键「进入支付宝」/「一键登录」（无需输入密码！）
            val trustBtn = svc.findNode(AlipayPage.PKG) { n ->
                val t = n.text?.toString()?.trim() ?: ""
                t == "进入支付宝" || t == "一键登录" || t == "本机号码一键登录"
            }
            if (trustBtn != null && trustBtn.second.width() > 40) {
                AppLog.i("AuthGuard: 命中信任设备一键登录，点击「${trustBtn.first.text}」@ ${trustBtn.second.toShortString()}")
                Human.tapRect(svc, trustBtn.second)
                tappedTrustLogin = true
                notAlipayAfterTrust = 0
                Human.sleep(3200, 4500)
                return@repeat
            }

            // 已点过一键登录且正在过启动/过渡页；若登录完后支付宝退回桌面 (NOT_ALIPAY)，重新拉起蚂蚁森林确认登录态
            if (tappedTrustLogin && (state == PageState.ALIPAY_OTHER || state == PageState.NOT_ALIPAY)) {
                if (state == PageState.NOT_ALIPAY) {
                    notAlipayAfterTrust++
                    if (notAlipayAfterTrust == 2 || notAlipayAfterTrust == 5) {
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
                    val t = n.text?.toString() ?: ""
                    t.contains("重新登录") || t.contains("去登录") || t == "确定"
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
                AppLog.w("AuthGuard: 当前非一键信任登录页且未保存登录密码，跳过自动重登 (state=$state, texts=${texts.size})")
                return false
            }

            val pwdField = svc.findNode(AlipayPage.PKG) { n ->
                val cls = n.className?.toString() ?: ""
                val hint = (n.hintText?.toString() ?: "") + (n.text?.toString() ?: "")
                cls.contains("EditText") && (n.isPassword || hint.contains("密码"))
            }

            if (pwdField == null) {
                // 若当前是验证码/一键登录页，先切换到密码登录
                val switchBtn = svc.findNode(AlipayPage.PKG) { n ->
                    val t = n.text?.toString() ?: ""
                    t.contains("密码登录") || t.contains("换个方式") || t.contains("其他登录方式")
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
                val cls = n.className?.toString() ?: ""
                cls.contains("CheckBox") && !n.isChecked
            }
            if (agree != null && agree.second.width() > 10) {
                Human.tapRect(svc, agree.second)
                Human.sleep(300, 500)
            }

            // 5) 点击登录按钮
            val loginBtn = svc.findNode(AlipayPage.PKG) { n ->
                val t = n.text?.toString()?.trim() ?: ""
                (t == "登录" || t == "登 录" || t == "同意并登录") && n.isClickable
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

        val finalState = AlipayPage.classify(svc.activePackage(), svc.collectTexts(AlipayPage.PKG))
        if (finalState == PageState.VERIFY) markVerifyCooldown(ctx)
        return finalState == PageState.FOREST || finalState == PageState.ALIPAY_OTHER
    }
}
