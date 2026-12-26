package com.antforest.auto.task

/**
 * 全局任务类型枚举：消除散落在 UI、Scheduler、TaskRunner、DebugReceiver 中的魔法字符串，
 * 同时保持 [id] 与已有 PendingIntent / ADB 广播参数 100% 向后兼容。
 */
enum class TaskType(val id: String) {
    MORNING_COLLECT("morning_collect"),
    FORCE_RELOGIN_COLLECT("force_relogin_collect"),
    COUNTDOWN_SNIPE("countdown_snipe"),
    HOURLY_STEAL("hourly_steal"),
    COLLECT_OWN("collect_own"),
    SCAN_COUNTDOWNS("scan_countdowns"),
    ENERGY_RAIN("energy_rain"),
    WHACK_MOLE("whack_mole"),
    PATROL("patrol"),
    EARN_CHANCES("earn_chances"),
    DAILY_REWARDS("daily_rewards"),
    M3_ALL("m3_all"),
    M1_PROBE("m1_probe"),
    DUMP("dump"),
    WAKE_ONLY("wake_only");

    companion object {
        fun fromId(raw: String?): TaskType? = entries.firstOrNull { it.id == raw }
    }
}
