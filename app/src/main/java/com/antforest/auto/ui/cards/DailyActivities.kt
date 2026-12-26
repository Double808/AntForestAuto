package com.antforest.auto.ui.cards

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import android.widget.Toast
import com.antforest.auto.data.Config
import com.antforest.auto.data.DailySummary
import com.antforest.auto.task.TaskRunner
import com.antforest.auto.task.TaskType

@Composable
fun DailyActivities(context: Context, daily: DailySummary, connected: Boolean) {
    Section("今日活动") {
        @Composable
        fun ActivityRow(name: String, task: TaskType, done: Boolean, progress: String? = null) {
            Row(Modifier.heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(name, Modifier.weight(1f))
                if (done) {
                    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.secondaryContainer) {
                        Text(progress ?: "已完成", Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                            style = MaterialTheme.typography.labelLarge)
                    }
                } else {
                    Hint(progress ?: "待完成")
                    TextButton(enabled = connected, onClick = { TaskRunner.launch(context, task, "ui") }) {
                        Text("开始")
                    }
                }
            }
        }
        ActivityRow("能量雨", TaskType.ENERGY_RAIN, daily.energyRainRounds >= 2, "${daily.energyRainRounds}/2 场")
        ActivityRow("打地鼠", TaskType.WHACK_MOLE, daily.whackMoleDone)
        ActivityRow("保护地巡护", TaskType.PATROL, daily.patrolDone)
        ActivityRow("赚抽奖次数", TaskType.EARN_CHANCES, daily.chancesDone)
        ActivityRow("每日奖励", TaskType.DAILY_REWARDS, daily.rewardsDone)
        Hint("自动参与的活动可在「计划」中调整。")
    }
}

@Composable
fun ActivitySettings(context: Context) {
    var rain by remember { mutableStateOf(Config.energyRainEnabled(context)) }
    var mole by remember { mutableStateOf(Config.whackMoleEnabled(context)) }
    var patrol by remember { mutableStateOf(Config.patrolEnabled(context)) }
    var chances by remember { mutableStateOf(Config.chancesEnabled(context)) }
    var rewards by remember { mutableStateOf(Config.dailyRewardsEnabled(context)) }
    var saved by remember { mutableStateOf(Config.energyRainFriend(context)) }
    var friend by remember { mutableStateOf(saved) }

    fun save() = Config.setM3Config(context, rain, mole, patrol, rewards, saved)

    Section("自动参与活动") {
        Hint("每天 12:00 后，随收取任务一起执行。")
        Toggle("能量雨", rain) { rain = it; save() }
        Toggle("打地鼠", mole) { mole = it; save() }
        Toggle("保护地巡护", patrol) { patrol = it; save() }
        Toggle("每日奖励", rewards) {
            Config.setChancesEnabled(context, chances)
            rewards = it
            save()
        }
        Toggle("赚抽奖次数", chances) {
            chances = it
            Config.setChancesEnabled(context, it)
        }
        Hint("分别领取「故宫的雪」和「戏灯迎新岁」的浏览奖励，不抽奖、不消耗活力值。")
        HorizontalDivider()
        OutlinedTextField(friend, { friend = it }, Modifier.fillMaxWidth(),
            label = { Text("能量雨赠送好友昵称") }, singleLine = true)
        Hint("留空时会赠送给列表中的第一位好友。")
        Button(enabled = friend.trim() != saved, onClick = {
            saved = friend.trim()
            friend = saved
            save()
            Toast.makeText(context, "赠送设置已保存", Toast.LENGTH_SHORT).show()
        }) { Text("保存赠送设置") }
    }
}
