package com.antforest.auto

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import kotlin.math.abs

/**
 * M2 核心收割引擎（基于红米 Note 12 Turbo 真机实测校准）：
 * 1) 收自己森林能量（严格限定天空 ROI y∈[0.19, 0.35]，杜绝误触 1v1 挑战与 1t 徽章）
 * 2) 偷好友能量：
 *    - 优先识别右侧黄色「一键收」按钮（双击卡生效时点 2 次即可收完整个好友！）
 *    - 若页面无「一键收」，自动降级逐球收取（同样支持双击卡 2 轮）
 *    - 通过顶部标题栏校验是否在好友森林（"xxx的蚂蚁森林"），误入其他页立刻返回恢复
 *    - 自动采集好友树上「还剩 MM:SS」未成熟能量球倒计时入队
 *    - 切下一位好友：优先点「找能量」，若在逛一逛模式则「上划找更多能量」
 * 3) 好友排行榜倒计时扫描 → 写入 CountdownStore 并自动预约精准蹲点
 */
object CollectEngine {

    private val HOUR_MIN_RE = Regex("(\\d+)\\s*小时\\s*(\\d+)?\\s*分?")
    private val MIN_RE = Regex("(\\d+)\\s*(?:分钟|分|’|')")
    private val MM_SS_RE = Regex("(\\d{1,2})\\s*[:：]\\s*(\\d{2})")
    private val SEC_RE = Regex("(\\d+)\\s*秒")

    fun parseCountdownMillis(text: String): Long? {
        val clean = text.replace(" ", "")
        if (clean.contains("过期") || clean.contains("天")) return null
        // 优先匹配 "还剩 18:36" 或 "03:45"（忽略 3 段式的 HH:MM:SS 长倒计时如 17:35:54）
        if (clean.count { it == ':' || it == '：' } == 1) {
            MM_SS_RE.find(clean)?.let { m ->
                val min = m.groupValues[1].toLongOrNull() ?: return null
                val sec = m.groupValues[2].toLongOrNull() ?: return null
                if (min in 0..90 && sec in 0..59 && (min > 0 || sec >= 5)) {
                    return (min * 60 + sec) * 1000L
                }
            }
        }
        HOUR_MIN_RE.find(clean)?.let { m ->
            val h = m.groupValues[1].toLongOrNull() ?: return null
            val min = m.groupValues[2].toLongOrNull() ?: 0L
            if (h in 0..24 && min in 0..59) return (h * 60 + min) * 60_000L
        }
        MIN_RE.find(clean)?.let { m ->
            val min = m.groupValues[1].toLongOrNull() ?: return null
            if (min in 1..600) return min * 60_000L
        }
        SEC_RE.find(clean)?.let { m ->
            val sec = m.groupValues[1].toLongOrNull() ?: return null
            if (sec in 5..180) return sec * 1000L
        }
        return null
    }

    private val OWN_OVERLAY_KW = listOf("我的活力值", "限时挑战", "稍等片刻", "日挑战", "去兑换", "去兌換")
    private val FRIEND_REVIVE_POPUP_KW = listOf(
        "复活能量", "激活好友", "帮好友复活", "帮TA复活", "帮TA激活",
        "立即复活", "立即激活", "去复活", "确认复活", "确认激活",
        "发消息提醒", "提醒TA收"
    )
    private val POPUP_DISMISS_EXACT = setOf(
        "取消", "暂不", "不了", "放弃", "关闭", "我知道了", "以后再说", "残忍拒绝", "关闭弹窗"
    )

    suspend fun scanOwnCountdowns(ctx: Context, svc: AutoService) {
        repeat(2) { attempt ->
            if (svc.activePackage() != AlipayPage.PKG || readPageTitle(svc).endsWith("的蚂蚁森林")) return
            val bmp = svc.screenshot() ?: return
            val w = bmp.width
            val h = bmp.height
            val capturedAt = System.currentTimeMillis()
            val items = try {
                val sky = Rect(w * 4 / 100, h * 17 / 100, w * 96 / 100, h * 42 / 100)
                Vision.ocr(bmp, sky)
            } finally {
                bmp.recycle()
            }
            val ocrSummary = items.joinToString(" | ") { it.text }
            if (attempt == 0 && OWN_OVERLAY_KW.any { ocrSummary.contains(it) }) {
                AppLog.w("自己森林天空区疑似被弹窗/活动页遮挡，返回重试: OCR=${items.take(6).joinToString(" | ") { it.text }}")
                svc.back()
                Human.sleep(1000, 1400)
                return@repeat
            }
            val validItems = items.filter { item ->
                val rx = item.bounds.exactCenterX() / w
                val ry = item.bounds.exactCenterY() / h
                !((rx > 0.80f && ry < 0.28f) || (rx < 0.45f && ry < 0.19f) || (rx < 0.30f && ry < 0.235f))
            }
            val own = mutableListOf<CountdownEntry>()
            val consumed = mutableSetOf<OcrItem>()
            for (item in validItems) {
                val duration = OwnCountdown.duration(item.text)
                if (duration != null) {
                    own += CountdownEntry("自己", capturedAt + duration, item.text, capturedAt, own = true)
                    consumed += item
                }
            }
            // 兼容两行倒计时（上行「还剩/可收取」，下行「O602 / 06.02」等 OCR 缺冒号或字母误识）
            for (hint in validItems) {
                if (hint in consumed || !OwnCountdown.isHintLabel(hint.text)) continue
                val below = validItems
                    .filter { other ->
                        other !== hint &&
                            other !in consumed &&
                            abs(other.bounds.exactCenterX() - hint.bounds.exactCenterX()) < w * 0.085f &&
                            (other.bounds.top - hint.bounds.bottom) in -15..(h * 45 / 1000)
                    }
                    .minByOrNull { abs(it.bounds.top - hint.bounds.bottom) } ?: continue
                val duration = OwnCountdown.durationAfterHint(below.text) ?: continue
                own += CountdownEntry("自己", capturedAt + duration, "${hint.text}${below.text}", capturedAt, own = true)
                consumed += hint
                consumed += below
            }
            if (own.isNotEmpty()) {
                CountdownStore.upsertAll(ctx, own)
                val detail = own.sortedBy { it.matureAtMillis }
                    .joinToString(", ") { "${it.rawText}→${it.formatTime()}" }
                AppLog.i("自己森林发现 ${own.size} 个倒计时: $detail")
                CountdownStore.scheduleNextSnipe(ctx)
            } else if (items.isNotEmpty()) {
                AppLog.i("自己森林天空区未发现倒计时，OCR=${items.take(8).joinToString(" | ") { it.text }}")
            }
            return
        }
    }

    /** 读取顶部导航栏标题（如 "蚂蚁森林" 或 "李壮壮的蚂蚁森林"）。 */
    fun readPageTitle(svc: AutoService): String {
        val node = svc.findNode(AlipayPage.PKG) { n ->
            n.viewIdResourceName?.endsWith(":id/textView_title") == true &&
                !n.text.isNullOrBlank()
        }
        return node?.first?.text?.toString()?.trim() ?: ""
    }

    /** 检测当前是否开启了双击卡（支持 AUTO 自动感知 / ON 强制 / OFF 关闭）。 */
    fun detectDoubleClickActive(ctx: Context, texts: List<String>): Boolean {
        return when (Config.doubleClickMode(ctx)) {
            "ON" -> true
            "OFF" -> false
            else -> texts.any { it.contains("双击卡") && !it.contains("已过期") }
        }
    }

    /**
     * 检测并关闭好友页弹出的复活能量/阻塞弹窗（不激活复活，直接关掉以防卡死后续偷取）。
     * @param forceBackIfNone 为 true 时，即便控件树未命中弹窗（如纯 Canvas 弹窗）也会尝试返回关闭。
     */
    private suspend fun dismissFriendPopup(svc: AutoService, forceBackIfNone: Boolean = false): Boolean {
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
            val hit = FRIEND_REVIVE_POPUP_KW.any { kw -> text.contains(kw) || desc.contains(kw) }
            if (!hit) return@findNode false
            val r = Rect()
            n.getBoundsInScreen(r)
            r.top in minPopupTop..maxPopupTop && r.width() > 20 && r.height() > 20
        } != null

        if (!hasAlertDialog && !hasReviveNode && !forceBackIfNone) return false

        val dismissBtn = svc.findNode(AlipayPage.PKG) { n ->
            if (!n.isVisibleToUser || !n.isClickable) return@findNode false
            val text = n.text?.toString()?.trim().orEmpty()
            val desc = n.contentDescription?.toString()?.trim().orEmpty()
            val match = text in POPUP_DISMISS_EXACT || desc in POPUP_DISMISS_EXACT || desc.contains("关闭")
            if (!match) return@findNode false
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

    /** 收取自己森林的能量球（最多 2 轮确认收净）。 */
    suspend fun collectCurrentForest(
        svc: AutoService,
        isFriend: Boolean,
        doubleClick: Boolean
    ): Int {
        val maxRounds = if (isFriend && doubleClick) 2 else 2
        var totalClicks = 0

        for (round in 1..maxRounds) {
            if (svc.activePackage() != AlipayPage.PKG) break
            val bmp = svc.screenshot() ?: break
            val balls = try {
                Vision.findEnergyBalls(bmp)
            } finally {
                bmp.recycle()
            }

            if (balls.isEmpty()) {
                if (round == 1) AppLog.i("${if (isFriend) "好友" else "自己"}森林: 未检测到可收能量球")
                break
            }

            AppLog.i(
                "${if (isFriend) "好友" else "自己"}森林 第${round}轮: 发现 ${balls.size} 颗球 " +
                    balls.joinToString(", ") { "${it.label}(${it.x.toInt()},${it.y.toInt()})" }
            )

            for (ball in balls) {
                if (svc.activePackage() != AlipayPage.PKG) return totalClicks
                Human.tap(svc, ball.x, ball.y, jitterPx = 10f)
                totalClicks++
                Human.sleep(230, 420)
                if (!isFriend) {
                    val title = readPageTitle(svc)
                    if (title.isNotEmpty() && title != "蚂蚁森林") {
                        AppLog.w("自己森林点击 (${ball.x.toInt()},${ball.y.toInt()}) 后误入页面 [title=$title]，执行返回")
                        svc.back()
                        Human.sleep(900, 1200)
                        return totalClicks
                    }
                } else {
                    val title = readPageTitle(svc)
                    if (title.isNotEmpty() && !title.endsWith("的蚂蚁森林")) {
                        AppLog.w("好友森林点击 (${ball.x.toInt()},${ball.y.toInt()}) 后误入页面 [title=$title]，执行返回")
                        svc.back()
                        Human.sleep(900, 1200)
                        return totalClicks
                    }
                    if (dismissFriendPopup(svc, forceBackIfNone = false)) {
                        AppLog.w("好友森林点击后触发复活/阻塞弹窗，已关闭并跳过该好友剩余球")
                        return totalClicks
                    }
                }
            }

            if (round < maxRounds) {
                Human.sleep(950L, 1250L)
            }
        }
        return totalClicks
    }

    /**
     * 好友森林专属高效收取：
     * 1) 顺手采集该好友树上「还剩 MM:SS」倒计时球写入 CountdownStore
     * 2) 优先识别右侧黄色「一键收」按钮（位于 1v1 挑战下方 y∈[0.48, 0.68]）：
     *    - 第 1 次点击后，只要模式不是 OFF，均等待 950~1250ms 后复查「一键收」是否仍在：
     *      - 仍在：说明双击卡可继续收取（兼容通知栏被「我的森林消息」覆盖导致的 AUTO 漏判），执行第 2 次点击
     *      - 已消失：说明已收净或触发支付宝机制仅允许收 1 次，直接结束不盲点
     * 3) 若该页未展示「一键收」，自动降级为天空区逐球收取。
     */
    private suspend fun collectFriendForestSmart(
        ctx: Context,
        svc: AutoService,
        friendName: String,
        doubleClick: Boolean
    ): Pair<Int, Int> {
        val bmp = svc.screenshot() ?: return 0 to 0
        val w = bmp.width
        val h = bmp.height
        var oneKeyBtn: Rect? = null
        var countdownsHarvested = 0

        try {
            // A) 顺手扫描树冠天空区的「还剩 MM:SS」未成熟倒计时球
            val skyOcr = Vision.ocr(bmp, Rect((w * 0.06f).toInt(), (h * 0.19f).toInt(), (w * 0.94f).toInt(), (h * 0.36f).toInt()))
            val now = System.currentTimeMillis()
            val cdEntries = ArrayList<CountdownEntry>()
            for (item in skyOcr) {
                if (!item.text.contains("还剩") && !item.text.contains(":")) continue
                val ms = parseCountdownMillis(item.text) ?: continue
                cdEntries += CountdownEntry(friendName, now + ms, item.text, now)
            }
            if (cdEntries.isNotEmpty()) {
                val earliest = cdEntries.minBy { it.matureAtMillis }
                CountdownStore.upsertAll(ctx, listOf(earliest))
                countdownsHarvested = 1
                AppLog.i("好友 [$friendName] 树上发现倒计时: ${earliest.rawText} → ${earliest.formatTime()}")
            }

            // B) 识别右侧「一键收」按钮（实测位于 x∈[0.65, 1.0], y∈[0.48, 0.66]，避开上方 1v1 挑战 y≈0.41）
            val rightRoi = Rect((w * 0.65f).toInt(), (h * 0.48f).toInt(), w, (h * 0.68f).toInt())
            val rightOcr = Vision.ocr(bmp, rightRoi)
            oneKeyBtn = Vision.findOcr(rightOcr, "一键收", "一键收取")?.bounds
        } finally {
            bmp.recycle()
        }

        if (oneKeyBtn != null) {
            val allowSecondCheck = doubleClick || Config.doubleClickMode(ctx) != "OFF"
            AppLog.i("好友 [$friendName] 命中「一键收」@ ${oneKeyBtn.toShortString()}，执行第1次收取 (双击卡=$doubleClick, 二次复查=$allowSecondCheck)")
            Human.tapRect(svc, oneKeyBtn)
            var clicks = 1
            if (allowSecondCheck) {
                Human.sleep(950, 1250)
                if (svc.activePackage() == AlipayPage.PKG) {
                    val bmp2 = svc.screenshot()
                    val secondBtn = if (bmp2 != null) {
                        try {
                            val r2 = Rect((bmp2.width * 0.65f).toInt(), (bmp2.height * 0.48f).toInt(), bmp2.width, (bmp2.height * 0.68f).toInt())
                            Vision.findOcr(Vision.ocr(bmp2, r2), "一键收", "一键收取")?.bounds
                        } finally {
                            bmp2.recycle()
                        }
                    } else null
                    if (secondBtn != null) {
                        Human.tapRect(svc, secondBtn)
                        clicks++
                        AppLog.i("好友 [$friendName] 复查仍存在「一键收」，完成第2次收取")
                    } else {
                        AppLog.i("好友 [$friendName] 复查「一键收」已消失，本次仅收取1次")
                    }
                }
            }
            return clicks to countdownsHarvested
        }

        // 降级：该页没有「一键收」按钮时，走天空区逐球收取
        AppLog.i("好友 [$friendName] 未见「一键收」，降级逐球收取")
        val clicks = collectCurrentForest(svc, isFriend = true, doubleClick = doubleClick)
        return clicks to countdownsHarvested
    }

    /** 从自己森林点「找能量 >」进入第一个可偷好友。 */
    suspend fun dismissTaobaoPrompt(svc: AutoService): Boolean {
        val security = "com.miui.securitycenter"
        if (svc.activePackage() != security) return false
        val prompt = svc.collectTexts(security).any {
            it.filterNot(Char::isWhitespace).contains("支付宝想要打开淘宝")
        }
        if (!prompt || svc.activePackage() != security) return false
        AppLog.w("检测到支付宝跳转淘宝提示，返回森林")
        svc.back()
        Human.sleep(900, 1200)
        return svc.activePackage() == AlipayPage.PKG
    }

    private suspend fun enterFirstFriendFromOwn(svc: AutoService): Boolean {
        repeat(3) { attempt ->
            if (svc.activePackage() != AlipayPage.PKG && !dismissTaobaoPrompt(svc)) return false
            val bmp = svc.screenshot() ?: return false
            val hit = try {
                val roi = Rect(bmp.width * 55 / 100, bmp.height * 56 / 100, bmp.width, bmp.height * 75 / 100)
                Vision.findOcr(Vision.ocr(bmp, roi), "找能量")
            } finally {
                bmp.recycle()
            }
            if (hit != null && svc.activePackage() == AlipayPage.PKG) {
                AppLog.i("首页识别到找能量，点击入口")
                if (Human.tapRect(svc, hit.bounds)) {
                    Human.sleep(2000, 2700)
                    if (!dismissTaobaoPrompt(svc)) return svc.activePackage() == AlipayPage.PKG
                }
            }
            if (attempt < 2) Human.sleep(700, 1000)
        }
        AppLog.w("未确认找能量入口，跳过好友收取")
        return false
    }

    /** 在好友页切换到下一位好友：优先找「找能量/逛一逛」按钮，否则执行「上划找更多能量」。 */
    private suspend fun goToNextFriend(svc: AutoService): Boolean {
        val bmp = svc.screenshot() ?: return false
        val w = bmp.width
        val h = bmp.height
        return try {
            // 检查是否已无更多好友
            val midOcr = Vision.ocr(bmp, Rect(0, (h * 0.35f).toInt(), w, (h * 0.96f).toInt()))
            // 若当前被复活能量等弹窗遮挡，先关闭弹窗再上划切好友，避免上划被弹窗吞掉
            if (midOcr.any { item -> FRIEND_REVIVE_POPUP_KW.any { kw -> item.text.contains(kw) } }) {
                AppLog.w("切好友前 OCR 检测到复活/阻塞弹窗，先关闭再切换")
                val ocrDismiss = midOcr.firstOrNull { it.text.trim() in POPUP_DISMISS_EXACT }
                if (ocrDismiss != null) {
                    Human.tapRect(svc, ocrDismiss.bounds)
                    Human.sleep(650, 950)
                } else {
                    dismissFriendPopup(svc, forceBackIfNone = true)
                }
                val afterTitle = readPageTitle(svc)
                if (afterTitle == "蚂蚁森林") {
                    AppLog.i("关闭弹窗后已回到自己森林，结束偷取")
                    return false
                }
                Human.swipe(svc, w * 0.5f, h * 0.78f, w * 0.5f, h * 0.22f, 280, 420)
                return true
            }
            if (midOcr.any { it.text.contains("没有更多") || it.text.contains("能量已被收完") || it.text.contains("返回我的森林") }) {
                AppLog.i("检测到没有更多可收好友")
                return false
            }
            // 若底部有「上划找更多能量」，直接上划切换（支付宝最新版逛一逛模式）
            if (midOcr.any { it.text.contains("上划找更多") || it.text.contains("上滑找更多") }) {
                AppLog.i("上划切换下一位好友")
                Human.swipe(svc, w * 0.5f, h * 0.78f, w * 0.5f, h * 0.22f, 280, 420)
                return true
            }
            // 否则查找右侧「找能量」按钮
            val findBtn = Vision.findOcr(midOcr.filter { it.bounds.left > w * 0.5f }, "找能量", "再逛", "逛一逛")
            if (findBtn != null) {
                AppLog.i("点击「${findBtn.text}」@ ${findBtn.bounds.toShortString()}")
                Human.tapRect(svc, findBtn.bounds)
                return true
            }
            // 最后兜底上划
            AppLog.i("兜底上划切换下一位好友")
            Human.swipe(svc, w * 0.5f, h * 0.78f, w * 0.5f, h * 0.22f, 280, 420)
            true
        } finally {
            bmp.recycle()
        }
    }

    /** 连续偷取好友能量（含「一键收 × 2」双击卡支持、标题栏防跑偏自愈、树上倒计时顺手采集）。 */
    suspend fun stealFriends(
        ctx: Context,
        svc: AutoService,
        doubleClickHint: Boolean,
        maxFriends: Int = 25
    ): Triple<Int, Int, Boolean> {
        var visits = 0
        var clicks = 0
        var doubleClick = doubleClickHint
        var lastFriendTitle = ""
        var sameFriendCount = 0

        if (!enterFirstFriendFromOwn(svc)) return Triple(0, 0, false)

        for (step in 1..maxFriends) {
            val texts = svc.collectTexts(AlipayPage.PKG)
            val state = AlipayPage.classify(svc.activePackage(), texts)
            if (state == PageState.VERIFY) {
                AppLog.w("偷好友中断：检测到安全验证")
                AuthGuard.markVerifyCooldown(ctx)
                return Triple(visits, clicks, true)
            }
            if (state != PageState.FOREST && state != PageState.ALIPAY_OTHER) {
                AppLog.w("偷好友中断：离开支付宝 ($state)")
                break
            }

            val title = readPageTitle(svc)
            // 若回到自己森林（标题为 "蚂蚁森林" 且含森林广场），说明已逛完一圈
            if (title == "蚂蚁森林" && texts.any { it.contains("森林广场") }) {
                AppLog.i("已回到自己森林，结束偷取")
                break
            }

            // 防跑偏校验：如果不是好友森林页（如误点进 1v1 挑战/神奇海洋/证书页），立刻返回恢复
            if (title.isNotEmpty() && !title.endsWith("的蚂蚁森林")) {
                AppLog.w("检测到跑偏页面 [title=$title]，执行返回恢复")
                svc.back()
                Human.sleep(1200, 1600)
                val recoveredTitle = readPageTitle(svc)
                if (!recoveredTitle.endsWith("的蚂蚁森林")) {
                    AppLog.w("返回后仍不在好友页 [title=$recoveredTitle]，结束本轮偷取")
                    break
                }
            }

            val curTitle = readPageTitle(svc).ifEmpty { "好友#$step" }
            val friendName = curTitle.removeSuffix("的蚂蚁森林")

            // 防原地死循环：首次停留在同一好友时先尝试关闭可能存在的弹窗并重试切换；连续 2 次仍未切换再判定结束
            if (curTitle == lastFriendTitle) {
                sameFriendCount++
                if (sameFriendCount == 1) {
                    AppLog.w("停留在 [$friendName]，尝试关闭可能存在的弹窗并重试切换下一位好友")
                    dismissFriendPopup(svc, forceBackIfNone = true)
                    val afterTitle = readPageTitle(svc)
                    if (afterTitle == "蚂蚁森林") {
                        AppLog.i("关闭弹窗返回后已回到自己森林，结束偷取")
                        break
                    }
                    if (afterTitle == curTitle || afterTitle.isEmpty()) {
                        if (!goToNextFriend(svc)) break
                        Human.sleep(2000, 2700)
                    }
                    continue
                }
                AppLog.i("连续停留在 [$friendName]，判定已无更多可偷好友，结束偷取")
                break
            } else {
                lastFriendTitle = curTitle
                sameFriendCount = 0
            }

            if (!doubleClick && texts.any { it.contains("双击") }) {
                doubleClick = true
                AppLog.i("好友页检测到双击卡生效")
            }

            visits++
            val (c, _) = collectFriendForestSmart(ctx, svc, friendName, doubleClick)
            clicks += c
            AppLog.i("好友 #$visits [$friendName] 完成: 点击 $c 次 (双击卡=$doubleClick)")

            Human.sleep(450, 750)
            if (!goToNextFriend(svc)) break
            Human.sleep(2000, 2700)
        }

        // 若偷好友过程中顺手采集到了树上倒计时，立刻更新预约闹钟
        CountdownStore.scheduleNextSnipe(ctx)
        return Triple(visits, clicks, false)
    }

    /**
     * 扫描自己森林下方「好友排行榜」中的倒计时，写入 CountdownStore 并预约下一次精准蹲点。
     */
    suspend fun scanFriendCountdowns(
        ctx: Context,
        svc: AutoService,
        maxScrolls: Int = 7
    ): Int {
        val dm = ctx.resources.displayMetrics
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()
        val found = ArrayList<CountdownEntry>()
        val now = System.currentTimeMillis()

        // 先向下滑 2 屏进入排行榜区域
        repeat(2) {
            if (svc.activePackage() != AlipayPage.PKG) return 0
            Human.swipe(svc, w * 0.5f, h * 0.78f, w * 0.5f, h * 0.24f)
            Human.sleep(900, 1250)
        }

        // 点进「查看更多好友 >」展开完整排行榜
        val moreNode = svc.findNode(AlipayPage.PKG) { n ->
            val t = n.text?.toString() ?: ""
            t.contains("查看更多好友") || t.contains("查看全部好友")
        }
        if (moreNode != null && moreNode.second.height() > 10 && moreNode.second.top in 150..(h * 0.94f).toInt()) {
            AppLog.i("点击「查看更多好友」")
            Human.tapRect(svc, moreNode.second)
            Human.sleep(1600, 2100)
        }

        for (page in 1..maxScrolls) {
            if (svc.activePackage() != AlipayPage.PKG) break
            val bmp = svc.screenshot() ?: break
            val items = try {
                Vision.ocr(bmp, Rect(0, (h * 0.12f).toInt(), bmp.width, (h * 0.94f).toInt()))
            } finally {
                bmp.recycle()
            }

            for (item in items) {
                val ms = parseCountdownMillis(item.text) ?: continue
                val cy = item.bounds.exactCenterY()
                val nameItem = items
                    .filter { other ->
                        other !== item &&
                            abs(other.bounds.exactCenterY() - cy) < 55f &&
                            other.bounds.left < item.bounds.left &&
                            other.bounds.left > w * 0.15f &&
                            other.bounds.left < w * 0.65f &&
                            !other.text.endsWith("g") &&
                            !other.text.endsWith("kg") &&
                            !other.text.contains("证书") &&
                            other.text.length in 1..16
                    }
                    .minByOrNull { abs(it.bounds.exactCenterY() - cy) }

                val friendName = nameItem?.text ?: "好友@${page}_${cy.toInt()}"
                val entry = CountdownEntry(
                    friendName = friendName,
                    matureAtMillis = now + ms,
                    rawText = item.text,
                    scannedAtMillis = now
                )
                found += entry
                AppLog.i("排行榜倒计时: [$friendName] ${item.text} → ${entry.formatTime()}")
            }

            if (items.any { it.text.contains("没有更多了") || it.text.contains("到底了") }) {
                AppLog.i("排行榜已滑到底部")
                break
            }

            Human.swipe(svc, w * 0.5f, h * 0.80f, w * 0.5f, h * 0.25f)
            Human.sleep(900, 1250)
        }

        if (found.isNotEmpty()) {
            CountdownStore.upsertAll(ctx, found)
            CountdownStore.scheduleNextSnipe(ctx)
        } else {
            AppLog.i("本次排行榜扫描未发现即将成熟的好友倒计时")
        }
        return found.size
    }
}
