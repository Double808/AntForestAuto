package com.antforest.auto.ui.cards

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import android.app.TimePickerDialog
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import com.antforest.auto.data.Config
import com.antforest.auto.data.CountdownStore
import com.antforest.auto.data.DoubleClickMode
import com.antforest.auto.schedule.Scheduler
import com.antforest.auto.task.TaskType
import java.time.LocalTime
import java.util.Locale

@Composable
internal fun Toggle(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = onChange)
        .heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
internal fun TimeButton(title: String, value: String, change: (String) -> Unit) {
    val context = LocalContext.current
    val time = runCatching { LocalTime.parse(value) }.getOrNull()
    OutlinedButton(onClick = {
        TimePickerDialog(context, { _, hour, minute ->
            change(String.format(Locale.ROOT, "%02d:%02d", hour, minute))
        }, time?.hour ?: 7, time?.minute ?: 0, true).show()
    }) { Text("$title  ${if (time == null) "请选择" else value}") }
}

@Composable
fun ScheduleConfigCard(context: Context) {
    var morningOn by remember { mutableStateOf(Config.morningEnabled(context)) }
    var morningTime by remember { mutableStateOf(Config.morningTime(context)) }
    var hourlyOn by remember { mutableStateOf(Config.hourlyEnabled(context)) }
    var dcMode by remember { mutableStateOf(Config.doubleClickModeEnum(context)) }
    var snipeOn by remember { mutableStateOf(Config.snipeEnabled(context)) }

    fun saveMorning() {
        Config.setMorningSchedule(context, morningOn, morningTime)
        if (morningOn) Scheduler.scheduleNextMorning(context)
        else Scheduler.cancel(context, TaskType.MORNING_COLLECT)
    }

    Section("定时收取") {
        Toggle("每日早间收取", morningOn) {
            morningOn = it
            saveMorning()
        }
        TimeButton("早间时间", morningTime) {
            morningTime = it
            saveMorning()
        }
        Hint("将在设定时间后的 4 分钟内开始。")
        HorizontalDivider()
        Toggle("定时收取好友能量", hourlyOn) {
            hourlyOn = it
            Config.setHourlyEnabled(context, it)
            if (it) Scheduler.scheduleNextHourlySteal(context)
            else Scheduler.cancel(context, TaskType.HOURLY_STEAL)
        }
        Hint("每天 07:00、07:30 及 08:00 至 23:00 每整点收取，最多延后 3 分钟。")
        HorizontalDivider()
        Toggle("能量成熟后自动补收", snipeOn) {
            snipeOn = it
            Config.setSnipeEnabled(context, it)
            if (it) CountdownStore.scheduleNextSnipe(context)
            else Scheduler.cancel(context, TaskType.COUNTDOWN_SNIPE)
        }
        Hint("根据自己和好友的倒计时安排补收。")
    }
    Section("双击卡") {
        Hint("使用双击卡时，可再次收取好友能量。")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DoubleClickMode.entries.forEach { mode ->
                FilterChip(selected = dcMode == mode, onClick = {
                    dcMode = mode
                    Config.setDoubleClickMode(context, mode.code)
                }, label = { Text(mode.displayLabel) })
            }
        }
    }
}
