package com.antforest.auto

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        KeepAliveService.start(this)
        setContent { MaterialTheme { Surface(Modifier.fillMaxSize()) { Screen() } } }
    }

    @Composable
    private fun Screen() {
        var tick by remember { mutableIntStateOf(0) }
        LaunchedEffect(Unit) { while (true) { delay(1500); tick++ } }
        val a11y by AutoService.connected.collectAsState()
        val logs by AppLog.lines.collectAsState()
        val countdowns by CountdownStore.entries.collectAsState()
        val daily by DailyStateStore.state.collectAsState()

        Column(
            Modifier
                .fillMaxSize()
                .padding(12.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("森林助手 · M3 完整版", style = MaterialTheme.typography.titleLarge)

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(10.dp)) {
                    tick.let { }
                    StatusRow("无障碍服务", a11y)
                    StatusRow("忽略电池优化", DeviceCtl.isIgnoringBatteryOpt(this@MainActivity))
                    StatusRow("未设置安全锁屏(可自动解锁)", !DeviceCtl.isDeviceSecure(this@MainActivity))
                    StatusRow("已保存登录密码", CredentialStore.hasPassword(this@MainActivity))
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = {
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }) { Text("无障碍设置") }
                OutlinedButton(onClick = {
                    startActivity(
                        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
                    )
                }) { Text("电池白名单") }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(onClick = { TaskRunner.launch(this@MainActivity, "morning_collect", "ui") }) {
                    Text("全量收割")
                }
                OutlinedButton(onClick = { TaskRunner.launch(this@MainActivity, "collect_own", "ui") }) {
                    Text("仅收自己")
                }
                OutlinedButton(onClick = { TaskRunner.launch(this@MainActivity, "scan_countdowns", "ui") }) {
                    Text("扫倒计时")
                }
            }

            ScheduleAndDoubleClickCard()
            M3ActivitiesCard(daily)
            CountdownQueueCard(countdowns)
            ReloginCard()

            Text("运行日志", style = MaterialTheme.typography.titleSmall)
            val listState = rememberLazyListState()
            LaunchedEffect(logs.size) { if (logs.isNotEmpty()) listState.scrollToItem(logs.size - 1) }
            LazyColumn(
                Modifier
                    .fillMaxWidth()
                    .height(200.dp),
                state = listState
            ) {
                items(logs) { Text(it, fontSize = 11.sp, fontFamily = FontFamily.Monospace) }
            }
        }
    }

    @Composable
    private fun ScheduleAndDoubleClickCard() {
        var morningOn by remember { mutableStateOf(Config.morningEnabled(this)) }
        var morningTime by remember { mutableStateOf(Config.morningTime(this)) }
        var hourlyOn by remember { mutableStateOf(Config.hourlyEnabled(this)) }
        var dcMode by remember { mutableStateOf(Config.doubleClickMode(this)) }
        var snipeOn by remember { mutableStateOf(Config.snipeEnabled(this)) }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Text("每日早间收割 (+0~4分抖动)", fontSize = 13.sp)
                    Switch(checked = morningOn, onCheckedChange = {
                        morningOn = it
                        Config.setMorningSchedule(this@MainActivity, it, morningTime.trim())
                        if (it) Scheduler.scheduleNextMorning(this@MainActivity)
                        else Scheduler.cancel(this@MainActivity, "morning_collect")
                    })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        morningTime, { morningTime = it }, Modifier.weight(1f),
                        label = { Text("早间时间 HH:mm") }, singleLine = true
                    )
                    Button(onClick = {
                        Config.setMorningSchedule(this@MainActivity, morningOn, morningTime.trim())
                        if (morningOn) Scheduler.scheduleNextMorning(this@MainActivity)
                        else Scheduler.cancel(this@MainActivity, "morning_collect")
                    }) { Text("生效") }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Text("07:00、07:30 及 08:00~23:00 定时收取 (+0~3分抖动)", fontSize = 13.sp)
                    Switch(checked = hourlyOn, onCheckedChange = {
                        hourlyOn = it
                        Config.setHourlyEnabled(this@MainActivity, it)
                        if (it) Scheduler.scheduleNextHourlySteal(this@MainActivity)
                        else Scheduler.cancel(this@MainActivity, "hourly_steal")
                    })
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Text("自己和好友倒计时自动收取", fontSize = 13.sp)
                    Switch(checked = snipeOn, onCheckedChange = {
                        snipeOn = it
                        Config.setSnipeEnabled(this@MainActivity, it)
                        if (it) CountdownStore.scheduleNextSnipe(this@MainActivity)
                        else Scheduler.cancel(this@MainActivity, "countdown_snipe")
                    })
                }
                Text("双击卡策略（收好友两次能量）", fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("AUTO" to "自动识别", "ON" to "强制开启", "OFF" to "关闭").forEach { (k, label) ->
                        FilterChip(
                            selected = dcMode == k,
                            onClick = {
                                dcMode = k
                                Config.setDoubleClickMode(this@MainActivity, k)
                                AppLog.i("双击卡策略已切换为: $k")
                            },
                            label = { Text(label) }
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun M3ActivitiesCard(daily: DailySummary) {
        var rainOn by remember { mutableStateOf(Config.energyRainEnabled(this)) }
        var moleOn by remember { mutableStateOf(Config.whackMoleEnabled(this)) }
        var patrolOn by remember { mutableStateOf(Config.patrolEnabled(this)) }
        var rewardsOn by remember { mutableStateOf(Config.dailyRewardsEnabled(this)) }
        var rainFriend by remember { mutableStateOf(Config.energyRainFriend(this)) }

        fun saveM3() = Config.setM3Config(this, rainOn, moleOn, patrolOn, rewardsOn, rainFriend)

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("M3 日常活动 (今日 ${daily.day})", fontSize = 13.sp)
                    OutlinedButton(onClick = { DailyStateStore.resetToday(this@MainActivity) }) { Text("重置今日") }
                }
                Text(
                    "能量雨: ${daily.energyRainRounds}/2  |  打地鼠: ${if (daily.whackMoleDone) "✓" else "待做"}  |  巡护: ${if (daily.patrolDone) "✓" else "待做"}  |  领奖励: ${if (daily.rewardsDone) "✓" else "待做"}",
                    fontSize = 12.sp,
                    color = Color(0xFF2E7D32)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = rainOn, onClick = { rainOn = !rainOn; saveM3() }, label = { Text("能量雨") })
                    FilterChip(selected = moleOn, onClick = { moleOn = !moleOn; saveM3() }, label = { Text("打地鼠") })
                    FilterChip(selected = patrolOn, onClick = { patrolOn = !patrolOn; saveM3() }, label = { Text("巡护") })
                    FilterChip(selected = rewardsOn, onClick = { rewardsOn = !rewardsOn; saveM3() }, label = { Text("领奖励") })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        rainFriend, { rainFriend = it }, Modifier.weight(1f),
                        label = { Text("能量雨赠送好友昵称(留空送首位)") }, singleLine = true
                    )
                    Button(onClick = { saveM3(); AppLog.i("已保存 M3 配置，互助好友=${rainFriend.ifBlank { "默认首位" }}") }) {
                        Text("保存")
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { TaskRunner.launch(this@MainActivity, "energy_rain", "ui") }) { Text("测能量雨") }
                    OutlinedButton(onClick = { TaskRunner.launch(this@MainActivity, "whack_mole", "ui") }) { Text("测打地鼠") }
                    OutlinedButton(onClick = { TaskRunner.launch(this@MainActivity, "patrol", "ui") }) { Text("测巡护") }
                    OutlinedButton(onClick = { TaskRunner.launch(this@MainActivity, "daily_rewards", "ui") }) { Text("领奖励") }
                }
            }
        }
    }

    @Composable
    private fun CountdownQueueCard(list: List<CountdownEntry>) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("能量倒计时队列 (${list.size})", fontSize = 13.sp)
                    if (list.isNotEmpty()) {
                        OutlinedButton(onClick = { CountdownStore.clear(this@MainActivity) }) { Text("清空") }
                    }
                }
                if (list.isEmpty()) {
                    Text("暂无能量倒计时（点上方「扫倒计时」或等待早间任务自动采集）", fontSize = 12.sp, color = Color.Gray)
                } else {
                    list.take(6).forEach { e ->
                        Text("• ${e.friendName}  →  ${e.formatTime()} (${e.rawText})", fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                    }
                }
            }
        }
    }

    @Composable
    private fun ReloginCard() {
        var start by remember { mutableStateOf(Config.reloginStart(this)) }
        var end by remember { mutableStateOf(Config.reloginEnd(this)) }
        var pwd by remember { mutableStateOf("") }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(10.dp)) {
                Text("被踢下线自动重登（仅在窗口内，窗口外让位主力机）", fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(start, { start = it }, Modifier.weight(1f), label = { Text("开始 HH:mm") }, singleLine = true)
                    OutlinedTextField(end, { end = it }, Modifier.weight(1f), label = { Text("结束 HH:mm") }, singleLine = true)
                }
                OutlinedTextField(
                    pwd, { pwd = it }, Modifier.fillMaxWidth(),
                    label = { Text("支付宝登录密码（Keystore 加密保存）") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                )
                Spacer(Modifier.height(4.dp))
                Button(onClick = {
                    Config.setReloginWindow(this@MainActivity, start.trim(), end.trim())
                    if (pwd.isNotEmpty()) {
                        CredentialStore.savePassword(this@MainActivity, pwd); pwd = ""
                    }
                    AppLog.i("已保存重登配置 ${start.trim()}~${end.trim()} 密码已存=${CredentialStore.hasPassword(this@MainActivity)}")
                }) { Text("保存") }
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
}
