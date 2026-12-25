package com.antforest.auto.ui.cards

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antforest.auto.data.CountdownEntry
import com.antforest.auto.data.CountdownStore

@Composable
fun CountdownQueueCard(context: Context, list: List<CountdownEntry>) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("能量倒计时队列 (${list.size})", fontSize = 13.sp)
                if (list.isNotEmpty()) {
                    OutlinedButton(onClick = { CountdownStore.clear(context) }) { Text("清空") }
                }
            }
            if (list.isEmpty()) {
                Text("暂无能量倒计时（点上方「扫倒计时」或等待早间任务自动采集）", fontSize = 12.sp, color = Color.Gray)
            } else {
                list.take(6).forEach { e ->
                    Text(
                        "• ${e.friendName}  →  ${e.formatTime()} (${e.rawText})",
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }
    }
}
