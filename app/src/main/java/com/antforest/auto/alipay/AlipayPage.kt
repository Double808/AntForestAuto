package com.antforest.auto.alipay

enum class PageState {
    NOT_ALIPAY,
    ALIPAY_OTHER,
    FOREST,
    LOGIN,
    KICKED,
    VERIFY
}

/** 支付宝页面状态识别与标题判定（纯函数，不依赖 Android UI 实例）。 */
object AlipayPage {
    const val PKG = "com.eg.android.AlipayGphone"
    const val FOREST_SCHEME = "alipays://platformapi/startapp?appId=60000002"
    const val OWN_FOREST_TITLE = "蚂蚁森林"
    private const val FRIEND_TITLE_SUFFIX = "的蚂蚁森林"

    private val verifyKeywords = listOf(
        "安全验证", "拖动滑块", "滑块", "人脸验证", "刷脸验证", "请完成验证", "身份验证",
        "短信验证", "图片验证", "图形验证码", "请输入验证码", "点击图中", "按顺序点击"
    )
    private val kickedKeywords = listOf(
        "其他设备登录", "在其他设备", "被迫下线", "下线通知", "已在另一台", "登录状态已失效", "重新登录"
    )
    private val loginKeywords = listOf(
        "密码登录", "验证码登录", "其他登录方式", "换个方式登录", "账号密码登录",
        "请输入密码", "登录支付宝", "开通信任登录", "进入支付宝", "管理信任设备", "欢迎注册支付宝"
    )
    private val forestKeywords = listOf(
        "找能量", "背包", "能量雨", "好友排行", "种树", "合种",
        "保护地", "蚂蚁森林", "绿色能量", "收取", "森林广场", "森林动态"
    )

    fun classify(pkg: String?, texts: List<String>): PageState {
        if (pkg != PKG) return PageState.NOT_ALIPAY
        val all = texts.joinToString("|")
        return when {
            verifyKeywords.any { it in all } -> PageState.VERIFY
            kickedKeywords.any { it in all } -> PageState.KICKED
            loginKeywords.any { it in all } || texts.any(AuthPolicy::isTrustOneTapLabel) -> PageState.LOGIN
            forestKeywords.count { it in all } >= 2 -> PageState.FOREST
            else -> PageState.ALIPAY_OTHER
        }
    }

    fun isOwnForestTitle(title: String): Boolean = title == OWN_FOREST_TITLE

    fun isFriendForestTitle(title: String): Boolean = title.endsWith(FRIEND_TITLE_SUFFIX)

    fun extractFriendName(title: String, fallbackStep: Int): String =
        title.ifEmpty { "好友#$fallbackStep" }.removeSuffix(FRIEND_TITLE_SUFFIX)
}
