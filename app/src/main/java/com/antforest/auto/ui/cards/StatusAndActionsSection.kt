package com.antforest.auto.ui.cards

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.core.net.toUri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antforest.auto.core.DeviceCtl
import com.antforest.auto.data.CredentialStore
import com.antforest.auto.task.TaskRunner
import com.antforest.auto.task.TaskType

@Composable
fun StatusAndActionsSection(
    context: Context,
    a11yConnected: Boolean,
    refreshTick: Int
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp)) {
            refreshTick.let { }
            StatusRow("无障碍服务", a11yConnected)
            StatusRow("忽略电池优化", DeviceCtl.isIgnoringBatteryOpt(context))
            StatusRow("未设置安全锁屏(可自动解锁)", !DeviceCtl.isDeviceSecure(context))
            StatusRow("已保存登录密码", CredentialStore.hasPassword(context))
        }
    }

    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedButton(onClick = {
            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }) { Text("无障碍设置") }
        OutlinedButton(onClick = {
            context.startActivity(
                Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    "package:${context.packageName}".toUri()
                )
            )
        }) { Text("电池白名单") }
    }

    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Button(onClick = { TaskRunner.launch(context, TaskType.MORNING_COLLECT, "ui") }) {
            Text("全量收割")
        }
        OutlinedButton(onClick = { TaskRunner.launch(context, TaskType.COLLECT_OWN, "ui") }) {
            Text("仅收自己")
        }
        OutlinedButton(onClick = { TaskRunner.launch(context, TaskType.SCAN_COUNTDOWNS, "ui") }) {
            Text("扫倒计时")
        }
    }
}

@Composable
private fun StatusRow(name: String, ok: Boolean) {
    Row {
        Text(if (ok) "● " else "○ ", color = if (ok) Color(0xFF2E7D32) else Color(0xFFC62828))
        Text(name, fontSize = 14.sp)
    }
}
