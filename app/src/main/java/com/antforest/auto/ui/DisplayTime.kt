package com.antforest.auto.ui

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal object DisplayTime {
    private val dateTime = DateTimeFormatter.ofPattern("M月d日 HH:mm:ss", Locale.CHINA)

    fun maturity(millis: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        Instant.ofEpochMilli(millis).atZone(zone).format(dateTime)

    fun validWindow(start: String, end: String): Boolean =
        runCatching { LocalTime.parse(start) != LocalTime.parse(end) }.getOrDefault(false)
}
