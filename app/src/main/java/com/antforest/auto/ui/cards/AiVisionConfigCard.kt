package com.antforest.auto.ui.cards

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.antforest.auto.ai.AiVisionClient
import com.antforest.auto.ai.AiVisionPolicy
import com.antforest.auto.data.AiUsageFormatter
import com.antforest.auto.data.AiUsageStore
import com.antforest.auto.data.AiUsageSummary
import com.antforest.auto.data.Config
import com.antforest.auto.data.CredentialStore
import kotlinx.coroutines.launch

@Composable
fun AiUsageOverviewCard(context: Context, usage: AiUsageSummary) {
    val enabled = Config.aiEnabled(context)
    val ready = Config.isAiReady(context)
    val statusText = when {
        !enabled -> "已关闭"
        ready -> "已启用 · ${Config.aiModel(context)}"
        else -> "默认开启 · 待填写网关地址"
    }
    Section("AI 视觉与 Token 统计") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(statusText, Modifier.weight(1f), fontWeight = FontWeight.Medium)
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = if (ready) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant
            ) {
                Text(
                    "今日 ${AiUsageFormatter.formatTokens(usage.todayTotalTokens)} tok",
                    Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
        Hint(
            "今日 ${usage.todayCalls} 次（失败 ${usage.todayFailedCalls}）· " +
                "入 ${AiUsageFormatter.formatTokens(usage.todayPromptTokens)} / 出 ${AiUsageFormatter.formatTokens(usage.todayCompletionTokens)}"
        )
        Hint(
            "累计 ${usage.totalCalls} 次 · 总计 ${AiUsageFormatter.formatTokens(usage.totalTotalTokens)} tokens" +
                if (usage.lastScene.isNotBlank()) " · 最近: ${usage.lastScene}(${usage.lastStatus})" else ""
        )
        if (!ready && enabled) {
            Hint("前往「设置 → AI 视觉辅助」填写本地 OpenAI 兼容网关地址与模型名称即可生效。")
        }
    }
}

@Composable
fun AiVisionConfigCard(context: Context) {
    val scope = rememberCoroutineScope()
    val usage by AiUsageStore.state.collectAsState()

    var enabled by remember { mutableStateOf(Config.aiEnabled(context)) }
    var baseUrl by remember { mutableStateOf(Config.aiBaseUrl(context)) }
    var model by remember { mutableStateOf(Config.aiModel(context)) }
    var apiKey by remember { mutableStateOf("") }
    var hasKey by remember { mutableStateOf(CredentialStore.hasAiApiKey(context)) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }
    var confirmClearAll by remember { mutableStateOf(false) }

    val normalizedPreview = remember(baseUrl) {
        AiVisionPolicy.normalizeChatCompletionsUrl(baseUrl)
    }

    Section("AI 视觉辅助（OpenAI 兼容网关）") {
        Hint("默认启用：领奖励选任务、巡护未知弹窗/步数角标及异常页恢复自动调用视觉模型；登录/验证码/支付页严禁上传截图，接口不可用时自动降级本地规则。")
        Toggle("启用 AI 视觉辅助", enabled) {
            enabled = it
            Config.setAiConfig(context, enabled, baseUrl, model)
        }
        OutlinedTextField(
            value = baseUrl,
            onValueChange = { baseUrl = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("网关地址 (Base URL)") },
            placeholder = { Text("http://192.168.1.10:8080/v1") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
        )
        if (normalizedPreview.isNotEmpty()) {
            Hint("请求端点：$normalizedPreview")
        }
        OutlinedTextField(
            value = model,
            onValueChange = { model = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("视觉模型名称 (Model)") },
            placeholder = { Text("如 qwen2.5-vl / gpt-4o-mini / gemini-2.5-flash") },
            singleLine = true
        )
        OutlinedTextField(
            value = apiKey,
            onValueChange = { apiKey = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(if (hasKey) "更新 API Key（留空保留原值）" else "API Key（可选，无鉴权网关可留空）") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = {
                val res = runCatching {
                    Config.setAiConfig(context, enabled, baseUrl, model)
                    if (apiKey.isNotBlank()) {
                        CredentialStore.saveAiApiKey(context, apiKey.trim())
                        apiKey = ""
                        hasKey = true
                    }
                }
                Toast.makeText(
                    context,
                    if (res.isSuccess) "AI 配置已保存" else "保存失败，请重试",
                    Toast.LENGTH_SHORT
                ).show()
            }) { Text("保存配置") }

            OutlinedButton(
                enabled = !testing && baseUrl.isNotBlank() && model.isNotBlank(),
                onClick = {
                    testing = true
                    testResult = "正在测试连通性..."
                    scope.launch {
                        val res = AiVisionClient.testConnection(context, baseUrl, model, apiKey)
                        testResult = res.getOrElse { "测试失败：${it.message}" }
                        testing = false
                    }
                }
            ) { Text(if (testing) "测试中..." else "测试连接") }

            if (hasKey) {
                TextButton(onClick = {
                    CredentialStore.clearAiApiKey(context)
                    hasKey = false
                    apiKey = ""
                    Toast.makeText(context, "已清除 API Key", Toast.LENGTH_SHORT).show()
                }) { Text("清 Key") }
            }
        }
        testResult?.let { Hint(it) }

        HorizontalDivider()
        Text("Token 消耗统计", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        Text(
            "今日：${AiUsageFormatter.formatTokens(usage.todayTotalTokens)} tokens" +
                "（输入 ${AiUsageFormatter.formatTokens(usage.todayPromptTokens)} / 输出 ${AiUsageFormatter.formatTokens(usage.todayCompletionTokens)}）",
            style = MaterialTheme.typography.bodyMedium
        )
        Hint("今日调用 ${usage.todayCalls} 次，失败 ${usage.todayFailedCalls} 次")
        Text(
            "累计：${AiUsageFormatter.formatTokens(usage.totalTotalTokens)} tokens" +
                "（输入 ${AiUsageFormatter.formatTokens(usage.totalPromptTokens)} / 输出 ${AiUsageFormatter.formatTokens(usage.totalCompletionTokens)}）",
            style = MaterialTheme.typography.bodyMedium
        )
        Hint("累计调用 ${usage.totalCalls} 次，失败 ${usage.totalFailedCalls} 次")
        if (usage.lastScene.isNotBlank()) {
            Hint(
                "最近调用：${usage.lastScene} · ${usage.lastModel} · ${usage.lastLatencyMs}ms · " +
                    "${usage.lastTotalTokens} tok · ${usage.lastStatus}"
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = {
                AiUsageStore.resetToday(context)
                Toast.makeText(context, "已重置今日统计", Toast.LENGTH_SHORT).show()
            }) { Text("重置今日") }
            TextButton(onClick = { confirmClearAll = true }) { Text("清空全部统计") }
        }
        if (confirmClearAll) {
            AlertDialog(
                onDismissRequest = { confirmClearAll = false },
                title = { Text("清空全部 Token 统计？") },
                text = { Text("将同时清零今日和历史累计调用次数与 Token 数据。") },
                confirmButton = {
                    TextButton(onClick = {
                        AiUsageStore.resetAll(context)
                        confirmClearAll = false
                    }) { Text("清空") }
                },
                dismissButton = {
                    TextButton(onClick = { confirmClearAll = false }) { Text("取消") }
                }
            )
        }
    }
}
