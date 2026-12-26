package com.antforest.auto.ai

/**
 * AI 视觉辅助纯领域策略（无 Android 依赖，便于本地 JVM 单测）：
 * 1) OpenAI 兼容端点 URL 归一化
 * 2) 本地安全硬护栏（敏感页禁止上传截图、高危操作硬拦截）
 * 3) OpenAI 响应 usage(token) 与结构化 JSON 动作解析
 */
object AiVisionPolicy {

    data class TokenUsage(
        val promptTokens: Long = 0L,
        val completionTokens: Long = 0L,
        val totalTokens: Long = 0L
    )

    sealed class ActionDecision {
        data class Tap(val id: Int, val reason: String = "") : ActionDecision()
        data class Back(val reason: String = "") : ActionDecision()
        data class Skip(val reason: String = "") : ActionDecision()
        data class Done(val reason: String = "") : ActionDecision()
    }

    data class RewardTaskPick(
        val id: Int,
        val title: String,
        val isExternal: Boolean,
        val isMiniGame: Boolean,
        val isTreasure: Boolean,
        val dwellSeconds: Int,
        val reason: String
    )

    private val sensitiveScreenKeywords = listOf(
        "请输入密码", "支付密码", "指纹支付", "面容支付", "刷脸验证", "人脸验证",
        "拖动滑块", "短信验证码", "请输入验证码", "安全验证", "密码登录", "登录支付宝",
        "银行卡", "转账金额", "确认付款", "立即付款", "立即支付", "收付款",
        "借呗", "花呗", "实名认证", "身份证"
    )

    private val dangerousActionKeywords = listOf(
        "下单", "去下单", "付款", "立即付款", "确认付款", "支付订单", "去支付", "立即支付", "确认支付", "支付密码",
        "购买", "充值", "转账", "借呗", "花呗", "贷款", "开通", "授权", "实名", "刷脸",
        "解绑", "注销", "删除", "去践行", "生活缴费", "话费"
    )

    private val thinkBlockRegex = Regex("""<think>[\s\S]*?</think>""", RegexOption.IGNORE_CASE)
    private val codeFenceRegex = Regex("""```(?:json)?\s*([\s\S]*?)```""", RegexOption.IGNORE_CASE)
    private val promptTokensRegex = Regex(""""prompt_tokens"\s*:\s*(\d+)""")
    private val completionTokensRegex = Regex(""""completion_tokens"\s*:\s*(\d+)""")
    private val totalTokensRegex = Regex(""""total_tokens"\s*:\s*(\d+)""")
    private val inputTokensRegex = Regex(""""input_tokens"\s*:\s*(\d+)""")
    private val outputTokensRegex = Regex(""""output_tokens"\s*:\s*(\d+)""")

    /** 将用户填写的任意网关地址归一化为 OpenAI `/chat/completions` 完整地址。 */
    fun normalizeChatCompletionsUrl(rawBaseUrl: String): String {
        val trimmed = rawBaseUrl.trim().trimEnd('/')
        if (trimmed.isEmpty()) return ""
        val withScheme = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            trimmed
        } else {
            "http://$trimmed"
        }
        return when {
            withScheme.endsWith("/chat/completions") -> withScheme
            withScheme.endsWith("/v1") -> "$withScheme/chat/completions"
            else -> "$withScheme/v1/chat/completions"
        }
    }

    /** 敏感页面硬拦截：登录、验证码、支付、金融页面严禁截屏上传。 */
    fun isSensitiveScreen(texts: List<String>): Boolean {
        val joined = texts.joinToString("|")
        return sensitiveScreenKeywords.any { it in joined }
    }

    /** 高危按钮/任务硬拦截：即便大模型选中也拒绝点击。 */
    fun isDangerousTarget(text: String): Boolean {
        val norm = text.trim().lowercase()
        if (norm.isEmpty()) return false
        return dangerousActionKeywords.any { it in norm }
    }

    /** 解析 OpenAI 兼容响应中的 usage token 统计（兼容 prompt_tokens / input_tokens）。 */
    fun parseUsage(rawResponseJson: String): TokenUsage {
        val prompt = promptTokensRegex.find(rawResponseJson)?.groupValues?.get(1)?.toLongOrNull()
            ?: inputTokensRegex.find(rawResponseJson)?.groupValues?.get(1)?.toLongOrNull()
            ?: 0L
        val completion = completionTokensRegex.find(rawResponseJson)?.groupValues?.get(1)?.toLongOrNull()
            ?: outputTokensRegex.find(rawResponseJson)?.groupValues?.get(1)?.toLongOrNull()
            ?: 0L
        val total = totalTokensRegex.find(rawResponseJson)?.groupValues?.get(1)?.toLongOrNull()
            ?: (prompt + completion)
        return TokenUsage(prompt, completion, total)
    }

    /** 清洗模型回复中的 `<think>` 思考块与 Markdown 代码围栏，提取核心 JSON 对象文本。 */
    fun extractJsonObject(rawContent: String): String? {
        val noThink = thinkBlockRegex.replace(rawContent, "").trim()
        val unwrapped = codeFenceRegex.find(noThink)?.groupValues?.get(1)?.trim() ?: noThink
        val start = unwrapped.indexOf('{')
        val end = unwrapped.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return unwrapped.substring(start, end + 1)
    }

    /** 解析通用动作 JSON：`{"action":"tap","id":2,"reason":"..."}` / `back` / `skip` / `done`。 */
    fun parseActionDecision(rawContent: String, validIds: Set<Int>): ActionDecision? {
        val obj = extractJsonObject(rawContent) ?: return null
        val action = readJsonString(obj, "action")?.lowercase() ?: return null
        val reason = readJsonString(obj, "reason").orEmpty()
        return when (action) {
            "tap", "click" -> {
                val id = readJsonInt(obj, "id") ?: return null
                if (id in validIds) ActionDecision.Tap(id, reason) else null
            }
            "back" -> ActionDecision.Back(reason)
            "skip", "none" -> ActionDecision.Skip(reason)
            "done", "exhausted" -> ActionDecision.Done(reason)
            else -> null
        }
    }

    /**
     * 解析「领奖励」任务筛选 JSON：
     * `{"action":"run","id":2,"title":"逛支付宝会员中心","external":false,"mini_game":false,"treasure":false,"dwell":16,"reason":"..."}`
     * 或 `{"action":"none","reason":"..."}`。
     */
    fun parseRewardTaskPick(rawContent: String, validIds: Set<Int>): RewardTaskPick? {
        val obj = extractJsonObject(rawContent) ?: return null
        val action = readJsonString(obj, "action")?.lowercase() ?: return null
        if (action != "run" && action != "tap") return null
        val id = readJsonInt(obj, "id") ?: return null
        if (id !in validIds) return null
        val title = readJsonString(obj, "title").orEmpty().trim()
        val reason = readJsonString(obj, "reason").orEmpty()
        if (isDangerousTarget(title) || isDangerousTarget(reason)) return null
        val isExternal = readJsonBoolean(obj, "external") ?: false
        val isMiniGame = readJsonBoolean(obj, "mini_game") ?: false
        val isTreasure = readJsonBoolean(obj, "treasure") ?: title.contains("寻宝")
        val rawDwell = readJsonInt(obj, "dwell")
        val dwell = when {
            isTreasure -> 6
            rawDwell != null -> rawDwell.coerceIn(6, 32)
            isMiniGame -> 20
            isExternal -> 18
            else -> 16
        }
        return RewardTaskPick(
            id = id,
            title = title,
            isExternal = isExternal,
            isMiniGame = isMiniGame,
            isTreasure = isTreasure,
            dwellSeconds = dwell,
            reason = reason
        )
    }

    /** 解析巡护角标步数 JSON：`{"steps":2}` 或纯数字回复。 */
    fun parseStepsNumber(rawContent: String): Int? {
        val noThink = thinkBlockRegex.replace(rawContent, "").trim()
        extractJsonObject(noThink)?.let { obj ->
            readJsonInt(obj, "steps")?.takeIf { it in 0..99 }?.let { return it }
        }
        val m = Regex("""\b(\d{1,2})\b""").find(noThink) ?: return null
        return m.groupValues[1].toIntOrNull()?.takeIf { it in 0..99 }
    }

    internal fun readJsonString(json: String, key: String): String? {
        val pattern = Regex(""""${Regex.escape(key)}"\s*:\s*"((?:[^"\\]|\\.)*)"""")
        val raw = pattern.find(json)?.groupValues?.get(1) ?: return null
        return unescapeJsonString(raw)
    }

    internal fun readJsonInt(json: String, key: String): Int? {
        val pattern = Regex(""""${Regex.escape(key)}"\s*:\s*"?(-?\d+)"?""")
        return pattern.find(json)?.groupValues?.get(1)?.toIntOrNull()
    }

    internal fun readJsonBoolean(json: String, key: String): Boolean? {
        val pattern = Regex(""""${Regex.escape(key)}"\s*:\s*(true|false)""", RegexOption.IGNORE_CASE)
        return pattern.find(json)?.groupValues?.get(1)?.lowercase()?.toBooleanStrictOrNull()
    }

    private fun unescapeJsonString(raw: String): String {
        val sb = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (c == '\\' && i + 1 < raw.length) {
                when (val n = raw[++i]) {
                    '"' -> sb.append('"')
                    '\\' -> sb.append('\\')
                    '/' -> sb.append('/')
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    't' -> sb.append('\t')
                    'u' -> if (i + 4 < raw.length) {
                        val hex = raw.substring(i + 1, i + 5)
                        hex.toIntOrNull(16)?.let { sb.append(it.toChar()); i += 4 } ?: sb.append("\\u")
                    }
                    else -> sb.append(n)
                }
            } else {
                sb.append(c)
            }
            i++
        }
        return sb.toString()
    }
}
