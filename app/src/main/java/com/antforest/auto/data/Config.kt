package com.antforest.auto.data

import android.content.Context
import androidx.core.content.edit
import java.time.LocalTime

/** 用户配置（SharedPreferences `cfg`，键名与历史版本 100% 兼容）。 */
object Config {
    private const val PREF_NAME = "cfg"
    private fun sp(ctx: Context) = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    /** 允许自动重登的时间窗口（主力机不用支付宝的时段）。格式 HH:mm，可跨零点。 */
    fun reloginStart(ctx: Context): String = sp(ctx).getString("relogin_start", "06:45")!!
    fun reloginEnd(ctx: Context): String = sp(ctx).getString("relogin_end", "08:30")!!
    fun setReloginWindow(ctx: Context, start: String, end: String) =
        sp(ctx).edit { putString("relogin_start", start).putString("relogin_end", end) }

    /** 每日早间全量收割时间 (HH:mm)，默认 07:05（实际触发会叠加 0~4 分钟随机抖动防风控）。 */
    fun morningEnabled(ctx: Context): Boolean = sp(ctx).getBoolean("morning_enabled", true)
    fun morningTime(ctx: Context): String = sp(ctx).getString("morning_time", "07:05")!!
    fun setMorningSchedule(ctx: Context, enabled: Boolean, time: String) =
        sp(ctx).edit { putBoolean("morning_enabled", enabled).putString("morning_time", time) }

    /** 双击卡策略：AUTO（自动识别页面文案） / ON（强制双击两轮） / OFF（仅单轮）。 */
    fun doubleClickMode(ctx: Context): String = sp(ctx).getString("double_click_mode", DoubleClickMode.AUTO.code)!!
    fun doubleClickModeEnum(ctx: Context): DoubleClickMode = DoubleClickMode.fromCode(doubleClickMode(ctx))
    fun setDoubleClickMode(ctx: Context, mode: String) =
        sp(ctx).edit { putString("double_click_mode", DoubleClickMode.fromCode(mode).code) }

    /** 每日 07:00、07:30 及 08:00~23:00 每小时自动收取好友能量开关。 */
    fun hourlyEnabled(ctx: Context): Boolean = sp(ctx).getBoolean("hourly_enabled", true)
    fun setHourlyEnabled(ctx: Context, enabled: Boolean) =
        sp(ctx).edit { putBoolean("hourly_enabled", enabled) }

    /** 自己与好友倒计时自动蹲点总开关。 */
    fun snipeEnabled(ctx: Context): Boolean = sp(ctx).getBoolean("snipe_enabled", true)
    fun setSnipeEnabled(ctx: Context, enabled: Boolean) =
        sp(ctx).edit { putBoolean("snipe_enabled", enabled) }

    /** 安全验证熔断冷却截止时间戳（遇到滑块/人脸/短信验证后 2 小时内停止自动重登）。 */
    fun verifyCooldownUntil(ctx: Context): Long = sp(ctx).getLong("verify_cooldown_until", 0L)
    fun setVerifyCooldownUntil(ctx: Context, untilMillis: Long) =
        sp(ctx).edit { putLong("verify_cooldown_until", untilMillis) }

    /** M3 活动开关与能量雨互助好友昵称。 */
    fun energyRainEnabled(ctx: Context): Boolean = sp(ctx).getBoolean("m3_rain", true)
    fun whackMoleEnabled(ctx: Context): Boolean = sp(ctx).getBoolean("m3_mole", true)
    fun patrolEnabled(ctx: Context): Boolean = sp(ctx).getBoolean("m3_patrol", true)
    fun chancesEnabled(ctx: Context) = sp(ctx).getBoolean("earn_chances", dailyRewardsEnabled(ctx))
    fun setChancesEnabled(ctx: Context, enabled: Boolean) = sp(ctx).edit { putBoolean("earn_chances", enabled) }
    fun dailyRewardsEnabled(ctx: Context): Boolean = sp(ctx).getBoolean("m3_rewards", true)
    fun energyRainFriend(ctx: Context): String = sp(ctx).getString("m3_rain_friend", "")!!

    fun setM3Config(
        ctx: Context,
        rain: Boolean,
        mole: Boolean,
        patrol: Boolean,
        rewards: Boolean,
        rainFriend: String
    ) = sp(ctx).edit {
        putBoolean("m3_rain", rain)
        putBoolean("m3_mole", mole)
        putBoolean("m3_patrol", patrol)
        putBoolean("m3_rewards", rewards)
        putString("m3_rain_friend", rainFriend.trim())
    }

    /** AI 视觉辅助配置（OpenAI 兼容接口，默认开启；填写 Base URL 与模型名后生效）。 */
    fun aiEnabled(ctx: Context): Boolean = sp(ctx).getBoolean("ai_enabled", true)
    fun aiBaseUrl(ctx: Context): String = sp(ctx).getString("ai_base_url", "")!!
    fun aiModel(ctx: Context): String = sp(ctx).getString("ai_model", "")!!
    fun aiTimeoutSec(ctx: Context): Int = sp(ctx).getInt("ai_timeout_sec", 25).coerceIn(8, 60)

    fun setAiConfig(
        ctx: Context,
        enabled: Boolean,
        baseUrl: String,
        model: String,
        timeoutSec: Int = aiTimeoutSec(ctx)
    ) = sp(ctx).edit {
        putBoolean("ai_enabled", enabled)
        putString("ai_base_url", baseUrl.trim())
        putString("ai_model", model.trim())
        putInt("ai_timeout_sec", timeoutSec.coerceIn(8, 60))
    }

    fun isAiReady(ctx: Context): Boolean =
        aiEnabled(ctx) && aiBaseUrl(ctx).isNotBlank() && aiModel(ctx).isNotBlank()

    fun inWindow(now: LocalTime, start: String, end: String): Boolean =
        TimeWindow.inWindow(now, start, end)
}
