package com.antforest.auto.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.antforest.auto.AutoService
import com.antforest.auto.core.AppLog
import com.antforest.auto.data.CountdownStore
import com.antforest.auto.data.DailyStateStore
import com.antforest.auto.ui.cards.CountdownQueueCard
import com.antforest.auto.ui.cards.LogConsoleSection
import com.antforest.auto.ui.cards.M3ActivitiesCard
import com.antforest.auto.ui.cards.ReloginConfigCard
import com.antforest.auto.ui.cards.ScheduleConfigCard
import com.antforest.auto.ui.cards.StatusAndActionsSection
import kotlinx.coroutines.delay

@Composable
fun DashboardScreen() {
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1500)
            tick++
        }
    }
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

        StatusAndActionsSection(context = ctx, a11yConnected = a11y, refreshTick = tick)
        ScheduleConfigCard(context = ctx)
        M3ActivitiesCard(context = ctx, daily = daily)
        CountdownQueueCard(context = ctx, list = countdowns)
        ReloginConfigCard(context = ctx)
        LogConsoleSection(logs = logs)
    }
}
