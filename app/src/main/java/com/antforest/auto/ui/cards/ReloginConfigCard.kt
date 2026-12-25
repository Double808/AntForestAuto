package com.antforest.auto.ui.cards

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antforest.auto.core.AppLog
import com.antforest.auto.data.Config
import com.antforest.auto.data.CredentialStore

@Composable
fun ReloginConfigCard(context: Context) {
    var start by remember { mutableStateOf(Config.reloginStart(context)) }
    var end by remember { mutableStateOf(Config.reloginEnd(context)) }
    var pwd by remember { mutableStateOf("") }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp)) {
            Text("被踢下线自动重登（优先信任设备一键登录，可选加密密码兜底）", fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    start,
                    { start = it },
                    Modifier.weight(1f),
                    label = { Text("开始 HH:mm") },
                    singleLine = true
                )
                OutlinedTextField(
                    end,
                    { end = it },
                    Modifier.weight(1f),
                    label = { Text("结束 HH:mm") },
                    singleLine = true
                )
            }
            OutlinedTextField(
                pwd,
                { pwd = it },
                Modifier.fillMaxWidth(),
                label = { Text("支付宝登录密码（Keystore 加密保存）") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
            )
            Spacer(Modifier.height(4.dp))
            Button(onClick = {
                Config.setReloginWindow(context, start.trim(), end.trim())
                if (pwd.isNotEmpty()) {
                    CredentialStore.savePassword(context, pwd)
                    pwd = ""
                }
                AppLog.i("已保存重登配置 ${start.trim()}~${end.trim()} 密码已存=${CredentialStore.hasPassword(context)}")
            }) { Text("保存") }
        }
    }
}
