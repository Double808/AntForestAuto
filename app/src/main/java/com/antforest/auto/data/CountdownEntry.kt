package com.antforest.auto.data

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class CountdownEntry(
    val friendName: String,
    val matureAtMillis: Long,
    val rawText: String,
    val scannedAtMillis: Long,
    val own: Boolean = false
) {
    fun formatTime(): String =
        SimpleDateFormat("HH:mm:ss", Locale.CHINA).format(Date(matureAtMillis))
}
