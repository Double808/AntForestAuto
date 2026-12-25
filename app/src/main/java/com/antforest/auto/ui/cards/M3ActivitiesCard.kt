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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antforest.auto.core.AppLog
import com.antforest.auto.data.Config
import com.antforest.auto.data.DailyStateStore
import com.antforest.auto.data.DailySummary
import com.antforest.auto.task.TaskRunner
import com.antforest.auto.task.TaskType

@Composable
fun M3ActivitiesCard(context: Context, daily: DailySummary) {
    var rainOn by remember { mutableStateOf(Config.energyRainEnabled(context)) }
    var moleOn by remember { mutableStateOf(Config.whackMoleEnabled(context)) }
    var patrolOn by remember { mutableStateOf(Config.patrolEnabled(context)) }
    var rewardsOn by remember { mutableStateOf(Config.dailyRewardsEnabled(context)) }
    var rainFriend by remember { mutableStateOf(Config.energyRainFriend(context)) }

    fun saveM3() = Config.setM3Config(context, rainOn, moleOn, patrolOn, rewardsOn, rainFriend)

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("M3 日常活动 · 12:00 后自动触发 (今日 ${daily.day})", fontSize = 13.sp)
                OutlinedButton(onClick = { DailyStateStore.resetToday(context) }) { Text("重置今日") }
            }
            Text(
                "能量雨: ${daily.energyRainRounds}/2  |  " +
                    "打地鼠: ${if (daily.whackMoleDone) "✓" else "待做"}  |  " +
                    "巡护: ${if (daily.patrolDone) "✓" else "待做"}  |  " +
                    "领奖励: ${if (daily.rewardsDone) "✓" else "待做"}",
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
                    rainFriend,
                    { rainFriend = it },
                    Modifier.weight(1f),
                    label = { Text("能量雨赠送好友昵称(留空送首位)") },
                    singleLine = true
                )
                Button(onClick = {
                    saveM3()
                    AppLog.i("已保存 M3 配置，互助好友=${rainFriend.ifBlank { "默认首位" }}")
                }) { Text("保存") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = { TaskRunner.launch(context, TaskType.ENERGY_RAIN, "ui") }) { Text("测能量雨") }
                OutlinedButton(onClick = { TaskRunner.launch(context, TaskType.WHACK_MOLE, "ui") }) { Text("测打地鼠") }
                OutlinedButton(onClick = { TaskRunner.launch(context, TaskType.PATROL, "ui") }) { Text("测巡护") }
                OutlinedButton(onClick = { TaskRunner.launch(context, TaskType.DAILY_REWARDS, "ui") }) { Text("领奖励") }
            }
        }
    }
}
