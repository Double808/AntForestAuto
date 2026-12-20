package com.antforest.auto

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.time.LocalTime
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** 用户配置（SharedPreferences）。 */
object Config {
    private fun sp(ctx: Context) = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)

    /** 允许自动重登的时间窗口（主力机不用支付宝的时段）。格式 HH:mm，可跨零点。 */
    fun reloginStart(ctx: Context) = sp(ctx).getString("relogin_start", "06:45")!!
    fun reloginEnd(ctx: Context) = sp(ctx).getString("relogin_end", "08:30")!!
    fun setReloginWindow(ctx: Context, start: String, end: String) =
        sp(ctx).edit().putString("relogin_start", start).putString("relogin_end", end).apply()

    /** 每日早间全量收割时间 (HH:mm)，默认 07:05（实际触发会叠加 0~5 分钟随机抖动防风控）。 */
    fun morningEnabled(ctx: Context) = sp(ctx).getBoolean("morning_enabled", true)
    fun morningTime(ctx: Context) = sp(ctx).getString("morning_time", "07:05")!!
    fun setMorningSchedule(ctx: Context, enabled: Boolean, time: String) =
        sp(ctx).edit().putBoolean("morning_enabled", enabled).putString("morning_time", time).apply()

    /** 双击卡策略：AUTO（自动识别页面文案） / ON（强制双击两轮） / OFF（仅单轮）。 */
    fun doubleClickMode(ctx: Context) = sp(ctx).getString("double_click_mode", "AUTO")!!
    fun setDoubleClickMode(ctx: Context, mode: String) =
        sp(ctx).edit().putString("double_click_mode", mode).apply()

    /** 每日 08:00~23:00 每小时自动收取好友能量开关。 */
    fun hourlyEnabled(ctx: Context) = sp(ctx).getBoolean("hourly_enabled", true)
    fun setHourlyEnabled(ctx: Context, enabled: Boolean) =
        sp(ctx).edit().putBoolean("hourly_enabled", enabled).apply()

    /** 好友倒计时自动蹲点总开关。 */
    fun snipeEnabled(ctx: Context) = sp(ctx).getBoolean("snipe_enabled", true)
    fun setSnipeEnabled(ctx: Context, enabled: Boolean) =
        sp(ctx).edit().putBoolean("snipe_enabled", enabled).apply()

    /** 安全验证熔断冷却截止时间戳（遇到滑块/人脸/短信验证后 2 小时内停止自动重登）。 */
    fun verifyCooldownUntil(ctx: Context) = sp(ctx).getLong("verify_cooldown_until", 0L)
    fun setVerifyCooldownUntil(ctx: Context, untilMillis: Long) =
        sp(ctx).edit().putLong("verify_cooldown_until", untilMillis).apply()

    /** M3 活动开关与能量雨互助好友昵称。 */
    fun energyRainEnabled(ctx: Context) = sp(ctx).getBoolean("m3_rain", true)
    fun whackMoleEnabled(ctx: Context) = sp(ctx).getBoolean("m3_mole", true)
    fun patrolEnabled(ctx: Context) = sp(ctx).getBoolean("m3_patrol", true)
    fun dailyRewardsEnabled(ctx: Context) = sp(ctx).getBoolean("m3_rewards", true)
    fun energyRainFriend(ctx: Context) = sp(ctx).getString("m3_rain_friend", "")!!

    fun setM3Config(
        ctx: Context,
        rain: Boolean,
        mole: Boolean,
        patrol: Boolean,
        rewards: Boolean,
        rainFriend: String
    ) = sp(ctx).edit()
        .putBoolean("m3_rain", rain)
        .putBoolean("m3_mole", mole)
        .putBoolean("m3_patrol", patrol)
        .putBoolean("m3_rewards", rewards)
        .putString("m3_rain_friend", rainFriend.trim())
        .apply()

    fun inWindow(now: LocalTime, start: String, end: String): Boolean {
        val s = runCatching { LocalTime.parse(start) }.getOrNull() ?: return false
        val e = runCatching { LocalTime.parse(end) }.getOrNull() ?: return false
        return if (s <= e) now >= s && now < e else now >= s || now < e
    }
}

/** 支付宝登录密码：Android Keystore (AES-256-GCM) 硬件级加密，仅本机可解密。 */
object CredentialStore {
    private const val ALIAS = "antforest_cred_key"
    private fun sp(ctx: Context) = ctx.getSharedPreferences("cred", Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    fun hasPassword(ctx: Context) = sp(ctx).contains("pwd")

    fun savePassword(ctx: Context, plain: String) {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val ct = c.doFinal(plain.toByteArray(Charsets.UTF_8))
        val blob = c.iv + ct
        sp(ctx).edit().putString("pwd", Base64.encodeToString(blob, Base64.NO_WRAP)).apply()
    }

    fun loadPassword(ctx: Context): String? {
        val b64 = sp(ctx).getString("pwd", null) ?: return null
        return runCatching {
            val blob = Base64.decode(b64, Base64.NO_WRAP)
            val iv = blob.copyOfRange(0, 12)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
                .apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv)) }
            String(c.doFinal(blob, 12, blob.size - 12), Charsets.UTF_8)
        }.getOrNull()
    }

    fun clear(ctx: Context) = sp(ctx).edit().remove("pwd").apply()
}
