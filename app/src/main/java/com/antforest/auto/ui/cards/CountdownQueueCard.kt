package com.antforest.auto.ui.cards

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.antforest.auto.data.CountdownEntry
import com.antforest.auto.data.CountdownStore
import com.antforest.auto.ui.DisplayTime

@Composable
fun CountdownQueueCard(context: Context, list: List<CountdownEntry>) {
    var expanded by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    Section("能量倒计时") {
        if (list.isEmpty()) {
            Hint("暂无倒计时。扫描后，这里会显示预计成熟时间。")
        } else {
            val sorted = remember(list) { list.sortedBy { it.matureAtMillis } }
            for (entry in if (expanded) sorted else sorted.take(3)) {
                Row {
                    Text(if (entry.own) "自己" else entry.friendName, Modifier.weight(1f))
                    Text(DisplayTime.maturity(entry.matureAtMillis), color = MaterialTheme.colorScheme.primary)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                if (list.size > 3) TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) "收起" else "查看全部 ${list.size} 条")
                }
                TextButton(onClick = { confirm = true }) { Text("清空记录") }
            }
            if (confirm) AlertDialog(
                onDismissRequest = { confirm = false },
                title = { Text("清空倒计时？") },
                text = { Text("清空后将取消这些记录的自动补收。") },
                confirmButton = { TextButton(onClick = { CountdownStore.clear(context); confirm = false }) { Text("清空") } },
                dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } }
            )
        }
    }
}
