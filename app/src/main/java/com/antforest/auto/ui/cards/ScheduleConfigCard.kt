package com.antforest.auto.ui.cards

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antforest.auto.core.AppLog
import com.antforest.auto.data.Config
import com.antforest.auto.data.CountdownStore
import com.antforest.auto.data.DoubleClickMode
import com.antforest.auto.schedule.Scheduler
import com.antforest.auto.task.TaskType

@Composable
fun ScheduleConfigCard(context: Context) {
    var morningOn by remember { mutableStateOf(Config.morningEnabled(context)) }
    var morningTime by remember { mutableStateOf(Config.morningTime(context)) }
    var hourlyOn by remember { mutableStateOf(Config.hourlyEnabled(context)) }
    var dcMode by remember { mutableStateOf(Config.doubleClickModeEnum(context)) }
    var snipeOn by remember { mutableStateOf(Config.snipeEnabled(context)) }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("每日早间收割 (+0~4分抖动)", fontSize = 13.sp)
                Switch(checked = morningOn, onCheckedChange = {
                    morningOn = it
                    Config.setMorningSchedule(context, it, morningTime.trim())
                    if (it) Scheduler.scheduleNextMorning(context)
                    else Scheduler.cancel(context, TaskType.MORNING_COLLECT)
                })
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    morningTime,
                    { morningTime = it },
                    Modifier.weight(1f),
                    label = { Text("早间时间 HH:mm") },
                    singleLine = true
                )
                Button(onClick = {
                    Config.setMorningSchedule(context, morningOn, morningTime.trim())
                    if (morningOn) Scheduler.scheduleNextMorning(context)
                    else Scheduler.cancel(context, TaskType.MORNING_COLLECT)
                }) { Text("生效") }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("07:00、07:30 及 08:00~23:00 定时收取 (+0~3分抖动)", fontSize = 13.sp)
                Switch(checked = hourlyOn, onCheckedChange = {
                    hourlyOn = it
                    Config.setHourlyEnabled(context, it)
                    if (it) Scheduler.scheduleNextHourlySteal(context)
                    else Scheduler.cancel(context, TaskType.HOURLY_STEAL)
                })
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("自己和好友倒计时自动收取", fontSize = 13.sp)
                Switch(checked = snipeOn, onCheckedChange = {
                    snipeOn = it
                    Config.setSnipeEnabled(context, it)
                    if (it) CountdownStore.scheduleNextSnipe(context)
                    else Scheduler.cancel(context, TaskType.COUNTDOWN_SNIPE)
                })
            }
            Text("双击卡策略（收好友两次能量）", fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                DoubleClickMode.entries.forEach { mode ->
                    FilterChip(
                        selected = dcMode == mode,
                        onClick = {
                            dcMode = mode
                            Config.setDoubleClickMode(context, mode.code)
                            AppLog.i("双击卡策略已切换为: ${mode.code}")
                        },
                        label = { Text(mode.displayLabel) }
                    )
                }
            }
        }
    }
}
