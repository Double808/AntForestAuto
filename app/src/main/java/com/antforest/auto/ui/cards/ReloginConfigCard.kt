package com.antforest.auto.ui.cards

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import android.widget.Toast
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.antforest.auto.data.Config
import com.antforest.auto.data.CredentialStore
import com.antforest.auto.ui.DisplayTime

@Composable
fun ReloginConfigCard(context: Context) {
    var start by remember { mutableStateOf(Config.reloginStart(context)) }
    var end by remember { mutableStateOf(Config.reloginEnd(context)) }
    var pwd by remember { mutableStateOf("") }
    var hasPassword by remember { mutableStateOf(CredentialStore.hasPassword(context)) }
    var confirm by remember { mutableStateOf(false) }
    val valid = DisplayTime.validWindow(start, end)

    Section("支付宝自动登录") {
        Hint("仅在以下时段尝试重新登录，可跨午夜。遇到安全验证时需手动处理。")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TimeButton("开始", start) { start = it }
            TimeButton("结束", end) { end = it }
        }
        if (!valid) Text("请选择不同的起止时间", color = MaterialTheme.colorScheme.error)
        OutlinedTextField(
            pwd, { pwd = it }, Modifier.fillMaxWidth(),
            label = { Text(if (hasPassword) "更新登录密码" else "登录密码（可选）") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
        )
        Hint(if (hasPassword) "密码已加密保存在本机，留空可保留原密码。" else "优先使用信任设备登录。填写密码后将加密保存在本机，用于备用登录。")
        Button(enabled = valid, onClick = {
            val result = runCatching {
                if (pwd.isNotEmpty()) {
                    CredentialStore.savePassword(context, pwd)
                    pwd = ""
                    hasPassword = true
                }
                Config.setReloginWindow(context, start, end)
            }
            Toast.makeText(context, if (result.isSuccess) "登录设置已保存" else "保存失败，请稍后重试", Toast.LENGTH_SHORT).show()
        }) { Text("保存登录设置") }
        if (hasPassword) TextButton(onClick = { confirm = true }) { Text("删除已存密码") }
        if (confirm) AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("删除本机保存的密码？") },
            text = { Text("仍可使用信任设备登录。") },
            confirmButton = { TextButton(onClick = {
                CredentialStore.clear(context)
                hasPassword = false
                pwd = ""
                confirm = false
            }) { Text("删除") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } }
        )
    }
}
