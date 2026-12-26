package com.antforest.auto.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import com.antforest.auto.AutoService
import com.antforest.auto.alipay.AlipayPage
import com.antforest.auto.core.AppLog
import com.antforest.auto.game.DailyRewardsPolicy

/**
 * 业务级 AI 视觉辅助入口（默认启用；调用失败或未配置网关时无缝降级回本地规则）。
 * 所有高危操作与敏感页面均受 [AiVisionPolicy] 本地硬护栏保护。
 */
object AiVisionAssistant {

    sealed class RewardPickOutcome {
        data class Picked(val pick: AiVisionPolicy.RewardTaskPick) : RewardPickOutcome()
        data class NoneOnPage(val reason: String) : RewardPickOutcome()
        object Unavailable : RewardPickOutcome()
    }

    fun isEnabledAndReady(ctx: Context): Boolean = AiVisionClient.isReady(ctx)

    /**
     * 领奖励抽屉任务筛选：直接看标注了 [1]..[N] 的屏幕截图，精准读取真实中文标题，
     * 避免 OCR 错字误杀或误点下单/未安装外部 App。
     */
    suspend fun pickDailyRewardTask(
        ctx: Context,
        svc: AutoService,
        buttons: List<Pair<String, Rect>>,
        attemptedKeys: Set<String>
    ): RewardPickOutcome {
        if (!isEnabledAndReady(ctx) || buttons.isEmpty()) return RewardPickOutcome.Unavailable
        val texts = svc.collectTexts(AlipayPage.PKG)
        if (AiVisionPolicy.isSensitiveScreen(texts)) return RewardPickOutcome.Unavailable

        val targets = buttons.mapIndexed { idx, (label, rect) ->
            MarkedTarget(idx + 1, label, rect)
        }
        val bmp = svc.screenshot() ?: return RewardPickOutcome.Unavailable
        val annotated = try {
            AiVisionClient.renderAnnotatedBitmap(bmp, targets)
        } finally {
            bmp.recycle()
        }

        val btnDesc = targets.joinToString("\n") { "[${it.id}] 按钮文案=${it.label}" }
        val triedDesc = if (attemptedKeys.isEmpty()) "无" else attemptedKeys.take(20).joinToString("、")
        val prompt = buildString {
            appendLine("当前是支付宝「蚂蚁森林-领奖励」任务列表截图，每个候选任务按钮已用红框编号 [1]..[${targets.size}] 标出。")
            appendLine("候选按钮列表：")
            appendLine(btnDesc)
            appendLine("本轮已尝试过/需跳过的任务：$triedDesc")
            appendLine()
            appendLine("请从尚未尝试的候选编号中，挑选第 1 个【安全可自动完成】的任务：")
            appendLine("1) 允许：支付宝内浏览/逛一逛/去看看/去参与（包括「去森林寻宝抽1t能量」这类进页退出即可领能量的任务）、淘宝/闲鱼/神奇鱼塘外跳停留任务、「玩一玩」小游戏停留任务。")
            appendLine("2) 严禁：下单/付款/购买/话费/缴费/借呗/花呗/开通/授权/绑定/实名、邀请好友/分享、需要闯关升级/通过1关的游戏、未安装的第三方 App（如快手/美团/抖音/百度/拼多多/京东/点淘/高德/饿了么/微博/知乎/小红书等）、以及「保护地/能量雨/浇水/合种」任务。")
            appendLine("3) 若当前屏所有未尝试任务都不安全或都已尝试过，返回 action=\"none\"。")
            appendLine()
            appendLine("严格只输出一行 JSON，不要任何解释：")
            appendLine("""{"action":"run","id":编号,"title":"左侧真实任务标题","external":是否跳淘宝或闲鱼,"mini_game":是否玩一玩小游戏,"treasure":是否森林寻宝,"dwell":建议停留秒数整数,"reason":"简短理由"}""")
            appendLine("""或 {"action":"none","reason":"简短理由"}""")
        }

        val res = try {
            AiVisionClient.chat(
                ctx = ctx,
                scene = "领奖励选任务",
                systemPrompt = "你是手机自动化视觉裁判，只输出严格 JSON，绝不选择任何涉及下单付款或高危权限的操作。",
                userPrompt = prompt,
                image = annotated,
                maxTokens = 220
            )
        } finally {
            annotated.recycle()
        } ?: return RewardPickOutcome.Unavailable

        val jsonObj = AiVisionPolicy.extractJsonObject(res.content) ?: return RewardPickOutcome.Unavailable
        val rawAction = AiVisionPolicy.readJsonString(jsonObj, "action")?.lowercase()
        if (rawAction == "none" || rawAction == "skip") {
            val reason = AiVisionPolicy.readJsonString(jsonObj, "reason").orEmpty()
            AppLog.i("AI视觉[领奖励选任务]: 当前屏无可做安全任务 ($reason)")
            return RewardPickOutcome.NoneOnPage(reason)
        }

        val pick = AiVisionPolicy.parseRewardTaskPick(res.content, targets.map { it.id }.toSet())
            ?: run {
                AppLog.w("AI视觉[领奖励选任务]: 响应未命中有效编号或被护栏过滤，降级本地规则 raw=${res.content.take(100)}")
                return RewardPickOutcome.Unavailable
            }
        val chosenBtn = targets.firstOrNull { it.id == pick.id } ?: return RewardPickOutcome.Unavailable
        // 本地二次硬护栏校验
        if (AiVisionPolicy.isDangerousTarget(chosenBtn.label) ||
            AiVisionPolicy.isDangerousTarget(pick.title) ||
            DailyRewardsPolicy.isBlockedTaskTitle(pick.title)
        ) {
            AppLog.w("AI视觉[领奖励选任务]: 本地护栏拦截高危/黑名单候选 [${pick.title}] (${chosenBtn.label})")
            return RewardPickOutcome.Unavailable
        }
        AppLog.i("AI视觉[领奖励选任务]: 选中 [${pick.id}] ${pick.title} (dwell=${pick.dwellSeconds}s, ${pick.reason})")
        return RewardPickOutcome.Picked(pick)
    }

    /** 保护地巡护：当本地规则无法识别弹窗时，用 VLM 标注按钮编号决策安全操作。 */
    suspend fun decidePatrolDialog(
        ctx: Context,
        svc: AutoService,
        dialogTexts: List<String>,
        buttons: List<Pair<String, Rect>>
    ): AiVisionPolicy.ActionDecision? {
        if (!isEnabledAndReady(ctx) || buttons.isEmpty()) return null
        if (AiVisionPolicy.isSensitiveScreen(dialogTexts)) return null

        val targets = buttons.mapIndexed { idx, (label, rect) ->
            MarkedTarget(idx + 1, label, rect)
        }
        val bmp = svc.screenshot() ?: return null
        val annotated = try {
            AiVisionClient.renderAnnotatedBitmap(bmp, targets)
        } finally {
            bmp.recycle()
        }

        val btnDesc = targets.joinToString("\n") { "[${it.id}] ${it.label}" }
        val prompt = buildString {
            appendLine("当前是支付宝「蚂蚁森林-保护地巡护」弹窗截图，可点击按钮已编号：")
            appendLine(btnDesc)
            appendLine("弹窗文案摘录：${dialogTexts.take(8).joinToString(" | ")}")
            appendLine("目标：安全收下奖励/继续巡护/领取或兑换步数/跳过动画/关闭无关弹窗。")
            appendLine("规则：绝不点付款/下单/开通/设为巡护伙伴/分享/邀请好友；若提示步数已用完且无免费可领项返回 action=\"done\"。")
            appendLine("""严格只输出一行 JSON：{"action":"tap","id":编号,"reason":"理由"} 或 {"action":"back","reason":"理由"} 或 {"action":"done","reason":"理由"}""")
        }

        val res = try {
            AiVisionClient.chat(
                ctx = ctx,
                scene = "巡护弹窗",
                systemPrompt = "你是蚂蚁森林巡护视觉裁判，只输出严格 JSON。",
                userPrompt = prompt,
                image = annotated,
                maxTokens = 160
            )
        } finally {
            annotated.recycle()
        } ?: return null

        val decision = AiVisionPolicy.parseActionDecision(res.content, targets.map { it.id }.toSet())
            ?: return null
        if (decision is AiVisionPolicy.ActionDecision.Tap) {
            val chosen = targets.firstOrNull { it.id == decision.id } ?: return null
            if (AiVisionPolicy.isDangerousTarget(chosen.label)) {
                AppLog.w("AI视觉[巡护弹窗]: 本地护栏拦截高危按钮 [${chosen.label}]")
                return null
            }
            AppLog.i("AI视觉[巡护弹窗]: 选中 [${decision.id}] ${chosen.label} (${decision.reason})")
        }
        return decision
    }

    /** 保护地巡护：当本地 OCR 读不出红底步数角标时，裁剪 Go 按钮右上角小图让 VLM 读数字。 */
    suspend fun readPatrolStepsBadge(ctx: Context, svc: AutoService, goRect: Rect): Int? {
        if (!isEnabledAndReady(ctx)) return null
        val bmp = svc.screenshot() ?: return null
        val crop = try {
            val r = Rect(
                (goRect.centerX() - 40).coerceIn(0, bmp.width - 1),
                (goRect.top - goRect.height() / 2).coerceIn(0, bmp.height - 1),
                (goRect.right + goRect.width() / 4).coerceIn(1, bmp.width),
                (goRect.top + goRect.height() / 2).coerceIn(1, bmp.height)
            )
            if (r.width() < 20 || r.height() < 20) return null
            Bitmap.createBitmap(bmp, r.left, r.top, r.width(), r.height())
        } finally {
            bmp.recycle()
        }

        val res = try {
            AiVisionClient.chat(
                ctx = ctx,
                scene = "巡护步数角标",
                systemPrompt = "你只负责读取图片红色圆圈角标里的数字，严格输出 JSON。",
                userPrompt = """请读取黄色 Go 按钮右上角红色圆圈角标里的剩余次数数字（如 ×2 返回 2，×0 返回 0）。若没有数字返回 {"steps":null}。严格只输出 JSON：{"steps":数字}""",
                image = crop,
                maxTokens = 48,
                maxWidth = 360
            )
        } finally {
            crop.recycle()
        } ?: return null

        val steps = AiVisionPolicy.parseStepsNumber(res.content)
        if (steps != null) {
            AppLog.i("AI视觉[巡护步数角标]: 识别剩余步数=$steps")
        }
        return steps
    }

    /** 通用页面恢复/定位：当卡在非预期页面或弹窗（如误点背包、支付宝首页）时，标注可点击项由 VLM 指路。 */
    suspend fun recoverScreen(
        ctx: Context,
        svc: AutoService,
        goal: String
    ): AiVisionPolicy.ActionDecision? {
        if (!isEnabledAndReady(ctx)) return null
        val texts = svc.collectTexts(AlipayPage.PKG)
        if (AiVisionPolicy.isSensitiveScreen(texts)) {
            AppLog.w("AI视觉[页面恢复]: 检测到敏感页面，禁止上传截图")
            return null
        }

        val rawNodes = svc.findAllNodes(AlipayPage.PKG, limit = 60) { n ->
            n.isVisibleToUser && n.isClickable
        }.mapNotNull { (n, r) ->
            if (r.width() < 28 || r.height() < 24 || r.top < 110) return@mapNotNull null
            val label = n.text?.toString()?.trim().orEmpty()
                .ifEmpty { n.contentDescription?.toString()?.trim().orEmpty() }
            if (AiVisionPolicy.isDangerousTarget(label)) return@mapNotNull null
            label.ifEmpty { "控件" } to r
        }.take(24)

        val targets = rawNodes.mapIndexed { idx, (label, rect) ->
            MarkedTarget(idx + 1, label, rect)
        }
        val bmp = svc.screenshot() ?: return null
        val annotated = try {
            AiVisionClient.renderAnnotatedBitmap(bmp, targets)
        } finally {
            bmp.recycle()
        }

        val btnDesc = if (targets.isEmpty()) "无可用编号按钮" else targets.joinToString("\n") { "[${it.id}] ${it.label}" }
        val prompt = buildString {
            appendLine("当前目标：$goal")
            appendLine("页面中可点击区域已用红框编号：")
            appendLine(btnDesc)
            appendLine("请判断当前页面状态，选择最安全的下一步：点击某编号（tap）、按返回键关闭浮层或退出子页（back）、或放弃（skip）。")
            appendLine("严禁点击下单/支付/转账/登录/验证码相关区域。")
            appendLine("""严格只输出一行 JSON：{"action":"tap","id":编号,"reason":"理由"} 或 {"action":"back","reason":"理由"} 或 {"action":"skip","reason":"理由"}""")
        }

        val res = try {
            AiVisionClient.chat(
                ctx = ctx,
                scene = "页面恢复",
                systemPrompt = "你是安卓自动化页面恢复助手，只输出严格 JSON。",
                userPrompt = prompt,
                image = annotated,
                maxTokens = 160
            )
        } finally {
            annotated.recycle()
        } ?: return null

        val decision = AiVisionPolicy.parseActionDecision(res.content, targets.map { it.id }.toSet())
            ?: return null
        if (decision is AiVisionPolicy.ActionDecision.Tap) {
            val chosen = targets.firstOrNull { it.id == decision.id } ?: return null
            if (AiVisionPolicy.isDangerousTarget(chosen.label)) return null
            AppLog.i("AI视觉[页面恢复]: 建议点击 [${chosen.id}] ${chosen.label} (${decision.reason})")
            if (svc.activePackage() == AlipayPage.PKG) {
                com.antforest.auto.core.Human.tapRect(svc, chosen.bounds)
            }
        } else if (decision is AiVisionPolicy.ActionDecision.Back) {
            AppLog.i("AI视觉[页面恢复]: 建议返回 (${decision.reason})")
            svc.back()
        }
        return decision
    }
}
