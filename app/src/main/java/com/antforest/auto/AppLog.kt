package com.antforest.auto

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 本地日志：logcat(tag=AntForest) + filesDir/logs/yyyyMMdd.log + 内存最近 300 行（供 UI 展示）。 */
object AppLog {
    const val TAG = "AntForest"
    val lines = MutableStateFlow<List<String>>(emptyList())
    private var dir: File? = null
    private val timeFmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.CHINA)
    private val dayFmt = SimpleDateFormat("yyyyMMdd", Locale.CHINA)
    private const val MAX_LOG_DAYS = 7

    fun init(ctx: Context) {
        dir = File(ctx.filesDir, "logs").apply { mkdirs() }
        dir?.let { cleanupOldLogs(it) }
    }

    private fun cleanupOldLogs(logDir: File) {
        val cutoff = System.currentTimeMillis() - MAX_LOG_DAYS * 24 * 60 * 60_000L
        logDir.listFiles()?.forEach { file ->
            if (file.isFile && file.name.endsWith(".log") && file.lastModified() < cutoff) {
                runCatching { file.delete() }
            }
        }
    }

    fun i(msg: String) = write(Log.INFO, "I", msg)
    fun w(msg: String) = write(Log.WARN, "W", msg)
    fun e(msg: String, t: Throwable? = null) =
        write(Log.ERROR, "E", if (t != null) "$msg | ${t.javaClass.simpleName}: ${t.message}" else msg)

    @Synchronized
    private fun write(prio: Int, lvl: String, msg: String) {
        val now = Date()
        val line = "${timeFmt.format(now)} $lvl $msg"
        Log.println(prio, TAG, msg)
        try {
            dir?.let { File(it, "${dayFmt.format(now)}.log").appendText(line + "\n") }
        } catch (_: Throwable) {
        }
        lines.value = (lines.value + line).takeLast(300)
    }
}
