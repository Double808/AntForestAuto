package com.antforest.auto.ui.cards

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun LogConsoleSection(logs: List<String>) {
    Text("运行日志", style = MaterialTheme.typography.titleSmall)
    val listState = rememberLazyListState()
    LaunchedEffect(logs.size) {
        if (logs.isNotEmpty()) listState.scrollToItem(logs.size - 1)
    }
    LazyColumn(
        Modifier
            .fillMaxWidth()
            .height(200.dp),
        state = listState
    ) {
        items(logs) { Text(it, fontSize = 11.sp, fontFamily = FontFamily.Monospace) }
    }
}
