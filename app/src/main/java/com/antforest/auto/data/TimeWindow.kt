package com.antforest.auto.data

import java.time.LocalTime

/** 双击卡策略枚举，保持与 SharedPreferences 持久化字符串（AUTO / ON / OFF）兼容。 */
enum class DoubleClickMode(val code: String, val displayLabel: String) {
    AUTO("AUTO", "自动识别"),
    ON("ON", "强制开启"),
    OFF("OFF", "关闭");

    companion object {
        fun fromCode(raw: String?): DoubleClickMode =
            entries.firstOrNull { it.code == raw } ?: AUTO
    }
}

/** 时间窗口判断纯函数（支持跨零点窗口，如 23:30~07:30）。 */
object TimeWindow {
    fun inWindow(now: LocalTime, start: String, end: String): Boolean {
        val s = runCatching { LocalTime.parse(start) }.getOrNull() ?: return false
        val e = runCatching { LocalTime.parse(end) }.getOrNull() ?: return false
        return if (s <= e) now >= s && now < e else now >= s || now < e
    }
}
