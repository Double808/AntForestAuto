package com.antforest.auto.game

/**
 * 日常「领奖励」抽屉的按钮识别、可见视口校验、安全浏览任务过滤与停留时长计算（纯函数，便于单测）。
 *
 * 借鉴 AntForest-ZhiYao 的安全任务过滤表与“严格区分直接领奖 vs 待完成浏览任务”原则。
 */
object DailyRewardsPolicy {

    private val directClaimKeywords = listOf("立即领取", "领取奖励", "领取", "立即签到", "签到", "开心收下", "收下")
    private val lotteryEntryLabels = setOf("去抽奖", "立即抽奖", "抽一抽", "去抽一抽")
    private val lotteryActionKeywords = listOf("立即抽奖", "抽一抽", "再抽一次", "开始抽奖", "免费抽奖")
    private val lotteryOverlayAnchors = listOf("次必得", "森林寻宝", "赶紧点击抽奖吧")
    private val jumpClaimKeywords = listOf("去领取")
    private val browseActionLabels = setOf("逛一逛", "去看看", "去浏览", "去完成", "去参与", "去逛逛", "继续看")
    private val blockedActionLabels = setOf("去下单", "去践行")
    private val drawerAnchorKeywords = listOf("关闭奖励弹窗", "我的活力值", "任务进度", "更多任务")
    private val popupDismissLabels = setOf("开心收下", "我知道了", "收下", "知道了", "好的")

    /** 仅拦截明确下单/付款/金融/未安装外部 App 等不可自动完成的任务（不误杀“支付宝”字样）。 */
    private val blockedTitleKeywords = listOf(
        "充值", "下单", "订单", "付款", "支付订单", "购买", "话费", "缴费",
        "贷款", "借呗", "花呗", "保险", "理财", "基金", "信用卡", "开通", "授权", "绑定", "实名", "刷脸",
        "快手", "美团", "抖音", "拼多多", "京东", "点淘", "饿了么", "小红书", "头条", "uc", "百度", "微博", "知乎", "高德", "夸克", "优酷", "飞猪", "携程",
        "新版保护地", "保护地", "能量雨", "浇水", "合种", "邀请", "分享", "好友", "答题",
        "闯关", "通过1关", "升级", "击杀", "招募", "小组件", "桌面", "践行", "地铁", "火车票", "etc"
    )

    /** 允许外跳并停留后返回领取的已安装 App 关键词（淘宝 / 闲鱼）。 */
    private val allowedExternalAppKeywords = listOf("淘宝", "闲鱼", "咸鱼")

    /** 允许进入挂机停留后返回领取的小游戏关键词。 */
    private val miniGameKeywords = listOf("玩一玩", "小游戏")

    private val dwellSecondsRegex = Regex("""(\d{1,2})\s*[秒sS]""")
    private val taskProgressRegex = Regex("""(\d+)\s*/\s*(\d+)""")

    /** 是否为可直接领取/签到的按钮（包含顶部阶梯“+40g立即领取”，排除跳页“去领取”及状态提示）。 */
    fun isClaimableButtonLabel(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty() ||
            trimmed in jumpClaimKeywords ||
            trimmed.contains("已领取") ||
            trimmed.contains("已签到") ||
            trimmed.contains("已完成") ||
            trimmed.contains("成功") ||
            trimmed.contains("返回")
        ) {
            return false
        }
        if (trimmed.endsWith("立即领取")) return true
        return directClaimKeywords.any { trimmed == it || (trimmed.length <= 5 && trimmed.contains(it)) }
    }

    /** 是否为抽屉内的抽奖入口按钮（如「去抽奖」）。 */
    fun isLotteryEntryLabel(text: String): Boolean = text.trim() in lotteryEntryLabels

    /** 是否为抽奖浮层内的“立即抽奖 / 抽一抽 / 再抽一次”动作按钮。 */
    fun isLotteryDrawButtonLabel(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || trimmed.contains("必得") || trimmed.contains("规则")) return false
        return lotteryActionKeywords.any { trimmed == it || (trimmed.length <= 6 && trimmed.contains(it)) }
    }

    /** 控件树文本是否表明「森林寻宝」抽奖浮层当前正盖在最上方。 */
    fun isLotteryOverlayOpen(texts: List<String>): Boolean =
        texts.any { t -> lotteryOverlayAnchors.any { anchor -> t.contains(anchor) } }

    /** 跳页型“去领取”按钮（需要点击后确认是否跳离抽屉，防止原地无限连点）。 */
    fun isJumpClaimButtonLabel(text: String): Boolean = text.trim() in jumpClaimKeywords

    /** 是否为可执行浏览任务的行动按钮。 */
    fun isBrowseActionButtonLabel(text: String): Boolean = text.trim() in browseActionLabels

    /** 是否为领奖后的确认弹窗按钮。 */
    fun isPopupDismissLabel(text: String): Boolean = text.trim() in popupDismissLabels

    /** 控件树/OCR 文本是否确认“领奖励”抽屉已打开。 */
    fun isRewardsDrawerOpen(texts: List<String>): Boolean =
        texts.any { t -> drawerAnchorKeywords.any { anchor -> t.contains(anchor) } }

    /**
     * 校验按钮是否真正处于屏幕可见视口内。
     * 支付宝 WebView 会把滚动区外的按钮上报为 height=0 且 top=bottom=screenHeight，必须过滤掉！
     */
    fun isVisibleInViewport(
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        screenWidth: Int,
        screenHeight: Int
    ): Boolean {
        val w = right - left
        val h = bottom - top
        if (w < 40 || h < 20) return false
        if (left < 0 || right > screenWidth + 20) return false
        return top >= (screenHeight * 0.14f).toInt() && bottom <= screenHeight - 60
    }

    /** 校验任务标题是否命中黑名单（高风险、外跳或不可自动完成）。 */
    fun isBlockedTaskTitle(title: String): Boolean {
        val lower = title.trim().lowercase()
        if (lower.isEmpty()) return true
        return blockedTitleKeywords.any { it in lower }
    }

    /** 判断某条卡片是否可执行：按钮属于 去看看/逛一逛/去参与 等（非去下单），且标题未命中硬黑名单。 */
    fun isSafeBrowseTask(title: String, buttonLabel: String): Boolean {
        val btn = buttonLabel.trim()
        if (btn in blockedActionLabels || !isBrowseActionButtonLabel(btn)) return false
        return !isBlockedTaskTitle(title)
    }

    /** 是否属于已安装且允许外跳（淘宝 / 闲鱼）的任务。 */
    fun isAllowedExternalAppTask(title: String): Boolean {
        val lower = title.trim().lowercase()
        return !isBlockedTaskTitle(title) && allowedExternalAppKeywords.any { it in lower }
    }

    /** 是否属于「玩一玩」小游戏停留领取任务。 */
    fun isMiniGameTask(title: String): Boolean {
        val lower = title.trim().lowercase()
        return !isBlockedTaskTitle(title) && miniGameKeywords.any { it in lower }
    }

    /** 从任务标题解析停留秒数（叠加 2 秒缓冲；玩一玩小游戏与外部 App 默认 18 秒更稳妥）。 */
    fun parseDwellSeconds(title: String): Int {
        val m = dwellSecondsRegex.find(title)
        val parsed = m?.groupValues?.getOrNull(1)?.toIntOrNull()
        if (parsed != null) return (parsed + 2).coerceIn(6, 32)
        return when {
            isMiniGameTask(title) -> 20
            isAllowedExternalAppTask(title) -> 18
            else -> 16
        }
    }

    /** 解析顶部「任务进度: done / total」。 */
    fun parseTaskProgress(texts: List<String>): Pair<Int, Int>? {
        val joined = texts.joinToString(" ")
        val idx = joined.indexOf("任务进度")
        val slice = if (idx >= 0) joined.substring(idx, minOf(joined.length, idx + 40)) else joined
        val m = taskProgressRegex.find(slice) ?: return null
        val done = m.groupValues[1].toIntOrNull() ?: return null
        val total = m.groupValues[2].toIntOrNull() ?: return null
        return if (total > 0 && done <= total) done to total else null
    }

    /** 归一化任务标题作为当日去重/失败黑名单键。 */
    fun normalizeTaskKey(title: String): String =
        title.trim().replace(Regex("\\s+"), "").take(24)
}
