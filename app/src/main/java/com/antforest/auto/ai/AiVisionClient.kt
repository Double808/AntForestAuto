package com.antforest.auto.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.util.Base64
import com.antforest.auto.core.AppLog
import com.antforest.auto.data.AiUsageStore
import com.antforest.auto.data.Config
import com.antforest.auto.data.CredentialStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class MarkedTarget(
    val id: Int,
    val label: String,
    val bounds: Rect
)

data class AiCompletionResult(
    val content: String,
    val usage: AiVisionPolicy.TokenUsage,
    val latencyMs: Long
)

/**
 * OpenAI 兼容视觉接口客户端（零第三方依赖，支持本地 HTTP/HTTPS 网关 + Set-of-Mark 编号标注 + Token 统计）。
 */
object AiVisionClient {

    private const val MAX_IMAGE_WIDTH = 720
    private const val JPEG_QUALITY = 76

    fun isReady(ctx: Context): Boolean = Config.isAiReady(ctx)

    /** 在截图副本上绘制带编号的红框与标签（Set-of-Mark），避免模型盲猜像素坐标。 */
    fun renderAnnotatedBitmap(source: Bitmap, targets: List<MarkedTarget>): Bitmap {
        val copy = source.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(copy)
        val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(220, 38, 38)
            style = Paint.Style.STROKE
            strokeWidth = 4f
        }
        val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(230, 185, 28, 28)
            style = Paint.Style.FILL
        }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 30f
            typeface = Typeface.DEFAULT_BOLD
        }
        for (t in targets) {
            canvas.drawRect(t.bounds, boxPaint)
            val tag = "[${t.id}]"
            val tw = textPaint.measureText(tag)
            val padX = 8f
            val pillH = 38f
            val left = t.bounds.left.toFloat().coerceIn(0f, (copy.width - tw - padX * 2).coerceAtLeast(0f))
            val top = (t.bounds.top - pillH).let { if (it < 0f) t.bounds.top.toFloat() else it }
            canvas.drawRect(left, top, left + tw + padX * 2, top + pillH, pillPaint)
            canvas.drawText(tag, left + padX, top + 29f, textPaint)
        }
        return copy
    }

    /** 调用本地/远程 OpenAI 兼容 `/chat/completions` 接口（可选附带图片），自动记录 Token 消耗。 */
    suspend fun chat(
        ctx: Context,
        scene: String,
        systemPrompt: String,
        userPrompt: String,
        image: Bitmap? = null,
        maxTokens: Int = 260,
        maxWidth: Int = MAX_IMAGE_WIDTH
    ): AiCompletionResult? {
        if (!isReady(ctx)) return null
        val url = AiVisionPolicy.normalizeChatCompletionsUrl(Config.aiBaseUrl(ctx))
        val model = Config.aiModel(ctx)
        val apiKey = CredentialStore.loadAiApiKey(ctx).orEmpty().trim()
        val timeoutMs = Config.aiTimeoutSec(ctx) * 1000
        return request(ctx, scene, url, model, apiKey, timeoutMs, systemPrompt, userPrompt, image, maxTokens, maxWidth)
    }

    /** 供「设置」页调用的连通性测试（允许直接用输入框中未保存的参数测试）。 */
    suspend fun testConnection(
        ctx: Context,
        rawBaseUrl: String,
        model: String,
        rawApiKey: String?
    ): Result<String> {
        val url = AiVisionPolicy.normalizeChatCompletionsUrl(rawBaseUrl)
        val cleanModel = model.trim()
        if (url.isEmpty() || cleanModel.isEmpty()) {
            return Result.failure(IllegalArgumentException("请先填写接口地址和模型名称"))
        }
        val apiKey = rawApiKey?.trim()?.takeIf { it.isNotEmpty() }
            ?: CredentialStore.loadAiApiKey(ctx).orEmpty().trim()
        val timeoutMs = Config.aiTimeoutSec(ctx) * 1000
        val res = request(
            ctx = ctx,
            scene = "连接测试",
            url = url,
            model = cleanModel,
            apiKey = apiKey,
            timeoutMs = timeoutMs,
            systemPrompt = "你是一个连通性测试助手。",
            userPrompt = "请仅回复 OK",
            image = null,
            maxTokens = 32,
            maxWidth = MAX_IMAGE_WIDTH
        )
        return if (res != null) {
            Result.success(
                "连接成功 (${res.latencyMs}ms, tokens=${res.usage.totalTokens}): ${res.content.take(40)}"
            )
        } else {
            val status = AiUsageStore.read(ctx).lastStatus
            Result.failure(IllegalStateException(status.ifBlank { "请求失败，请检查网关地址与模型名" }))
        }
    }

    private suspend fun request(
        ctx: Context,
        scene: String,
        url: String,
        model: String,
        apiKey: String,
        timeoutMs: Int,
        systemPrompt: String,
        userPrompt: String,
        image: Bitmap?,
        maxTokens: Int,
        maxWidth: Int
    ): AiCompletionResult? = withContext(Dispatchers.IO) {
        val t0 = System.currentTimeMillis()
        var conn: HttpURLConnection? = null
        try {
            val payload = buildRequestBody(model, systemPrompt, userPrompt, image, maxTokens, maxWidth)
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = minOf(8_000, timeoutMs)
                readTimeout = timeoutMs
                doInput = true
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                if (apiKey.isNotEmpty()) {
                    setRequestProperty("Authorization", "Bearer $apiKey")
                }
            }
            conn.outputStream.use { os ->
                os.write(payload.toByteArray(Charsets.UTF_8))
                os.flush()
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val latency = System.currentTimeMillis() - t0
            if (code !in 200..299) {
                val errMsg = "HTTP $code ${body.take(120)}"
                AppLog.w("AI视觉[$scene]: 请求失败 $errMsg (${latency}ms)")
                AiUsageStore.recordFailure(ctx, scene, model, latency, "HTTP $code")
                return@withContext null
            }

            val content = extractAssistantContent(body)
            val usage = AiVisionPolicy.parseUsage(body)
            if (content.isNullOrBlank()) {
                AppLog.w("AI视觉[$scene]: 响应无内容 (${latency}ms, tokens=${usage.totalTokens})")
                AiUsageStore.recordFailure(ctx, scene, model, latency, "空响应")
                return@withContext null
            }

            AiUsageStore.recordSuccess(
                ctx = ctx,
                scene = scene,
                model = model,
                promptTokens = usage.promptTokens,
                completionTokens = usage.completionTokens,
                totalTokens = usage.totalTokens,
                latencyMs = latency
            )
            AppLog.i(
                "AI视觉[$scene]: 耗时=${latency}ms " +
                    "tokens=${usage.totalTokens}(in=${usage.promptTokens},out=${usage.completionTokens})"
            )
            AiCompletionResult(content.trim(), usage, latency)
        } catch (t: Throwable) {
            val latency = System.currentTimeMillis() - t0
            val msg = t.message ?: t.javaClass.simpleName
            AppLog.w("AI视觉[$scene]: 异常 (${latency}ms) $msg")
            AiUsageStore.recordFailure(ctx, scene, model, latency, msg)
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun buildRequestBody(
        model: String,
        systemPrompt: String,
        userPrompt: String,
        image: Bitmap?,
        maxTokens: Int,
        maxWidth: Int
    ): String {
        val messages = JSONArray()
        messages.put(JSONObject().put("role", "system").put("content", systemPrompt))

        if (image != null) {
            val b64 = encodeJpegBase64(image, maxWidth)
            val parts = JSONArray()
            parts.put(JSONObject().put("type", "text").put("text", userPrompt))
            parts.put(
                JSONObject()
                    .put("type", "image_url")
                    .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$b64"))
            )
            messages.put(JSONObject().put("role", "user").put("content", parts))
        } else {
            messages.put(JSONObject().put("role", "user").put("content", userPrompt))
        }

        return JSONObject()
            .put("model", model)
            .put("temperature", 0.1)
            .put("max_tokens", maxTokens)
            .put("messages", messages)
            .toString()
    }

    private fun encodeJpegBase64(bitmap: Bitmap, maxWidth: Int): String {
        val scaled = if (bitmap.width > maxWidth && maxWidth > 0) {
            val h = (bitmap.height.toLong() * maxWidth / bitmap.width).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(bitmap, maxWidth, h, true)
        } else bitmap
        return try {
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }
    }

    private fun extractAssistantContent(rawJson: String): String? = runCatching {
        val root = JSONObject(rawJson)
        val choices = root.optJSONArray("choices") ?: return null
        if (choices.length() == 0) return null
        val message = choices.getJSONObject(0).optJSONObject("message") ?: return null
        val content = message.opt("content") ?: return null
        when (content) {
            is String -> content
            is JSONArray -> buildString {
                for (i in 0 until content.length()) {
                    val part = content.optJSONObject(i)
                    val text = part?.optString("text").orEmpty()
                    if (text.isNotEmpty()) append(text)
                }
            }
            else -> content.toString()
        }
    }.getOrNull()
}
