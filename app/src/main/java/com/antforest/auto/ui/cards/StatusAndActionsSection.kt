package com.antforest.auto.ui.cards

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import android.content.Intent
import android.provider.Settings
import androidx.core.net.toUri
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import com.antforest.auto.task.TaskRunner
import com.antforest.auto.task.TaskType

@Composable
internal fun Section(title: String, body: @Composable ColumnScope.() -> Unit) {
    Surface(shape = MaterialTheme.shapes.extraLarge, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            body()
        }
    }
}

@Composable
internal fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private fun accessibility(context: Context) {
    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
}

@Composable
fun StatusAndActionsSection(context: Context, a11yConnected: Boolean, running: Boolean) {
    Surface(shape = MaterialTheme.shapes.extraLarge, color = Color(0xFF10583F), contentColor = Color.White) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (running) {
                Text("任务进行中", style = MaterialTheme.typography.titleLarge)
                Text("请等待任务结束后再进行其他操作。")
                LinearProgressIndicator(Modifier.fillMaxWidth(), color = Color(0xFFD3F6BA))
                return@Column
            }
            Text(if (a11yConnected) "无障碍服务已连接" else "开启无障碍服务",
                style = MaterialTheme.typography.titleLarge)
            Text(if (a11yConnected) "收取自己和好友的成熟能量" else "在系统无障碍设置中找到「森林助手」，开启后即可收取能量。",
                style = MaterialTheme.typography.bodyMedium)
            Button(
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD3F6BA), contentColor = Color(0xFF143E29)),
                onClick = {
                    if (a11yConnected) TaskRunner.launch(context, TaskType.MORNING_COLLECT, "ui")
                    else accessibility(context)
                }
            ) { Text(if (a11yConnected) "一键收取" else "前往开启") }
            if (a11yConnected) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf("仅收自己" to TaskType.COLLECT_OWN, "扫描倒计时" to TaskType.SCAN_COUNTDOWNS).forEach { (name, type) ->
                        TextButton(onClick = { TaskRunner.launch(context, type, "ui") }, modifier = Modifier.weight(1f)) {
                            Text(name, color = Color.White)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun DeviceSettings(context: Context, connected: Boolean, unrestricted: Boolean, secure: Boolean) {
    Section("运行条件") {
        Text(if (connected) "无障碍服务已连接" else "无障碍服务未连接")
        OutlinedButton(onClick = { accessibility(context) }) { Text("无障碍设置") }
        HorizontalDivider()
        Text(if (unrestricted) "已允许后台运行" else "电池优化可能影响定时收取")
        if (!unrestricted) {
            OutlinedButton(onClick = {
                val request = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    "package:${context.packageName}".toUri())
                runCatching { context.startActivity(request) }.onFailure {
                    context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }
            }) { Text("允许后台运行") }
        }
        Hint(if (secure) "已设置安全锁屏，执行任务时可能需要手动解锁。" else "未设置安全锁屏，任务可自动唤醒并解锁手机。")
    }
}
