package com.antforest.auto.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.antforest.auto.AutoService
import com.antforest.auto.data.AiUsageStore
import com.antforest.auto.data.CountdownStore
import com.antforest.auto.data.DailyStateStore
import com.antforest.auto.task.TaskRunner
import com.antforest.auto.ui.cards.*

@Composable
fun DashboardScreen(unrestricted: Boolean, secure: Boolean) {
    val context = LocalContext.current
    val connected by AutoService.connected.collectAsState()
    var page by rememberSaveable { mutableIntStateOf(0) }
    val scroll = List(3) { rememberScrollState() }

    Scaffold(contentWindowInsets = WindowInsets.safeDrawing, topBar = {
        Surface {
            Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
                Text("森林助手", Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                    style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                PrimaryTabRow(selectedTabIndex = page) {
                    listOf("概览", "计划", "设置").forEachIndexed { index, title ->
                        Tab(
                            selected = page == index, onClick = { page = index },
                            selectedContentColor = MaterialTheme.colorScheme.primary,
                            unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            text = { Text(title, fontWeight = if (page == index) FontWeight.Bold else FontWeight.Normal) }
                        )
                    }
                }
            }
        }
    }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)
                .verticalScroll(scroll[page]).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            when (page) {
                0 -> {
                    val running by TaskRunner.isRunning.collectAsState()
                    StatusAndActionsSection(context, connected, running)
                    val daily by DailyStateStore.state.collectAsState()
                    DailyActivities(context, daily, connected && !running)
                    val aiUsage by AiUsageStore.state.collectAsState()
                    AiUsageOverviewCard(context, aiUsage)
                    val entries by CountdownStore.entries.collectAsState()
                    CountdownQueueCard(context, entries)
                }
                1 -> {
                    ScheduleConfigCard(context)
                    ActivitySettings(context)
                }
                else -> {
                    DeviceSettings(context, connected, unrestricted, secure)
                    AiVisionConfigCard(context)
                    ReloginConfigCard(context)
                }
            }
        }
    }
}
