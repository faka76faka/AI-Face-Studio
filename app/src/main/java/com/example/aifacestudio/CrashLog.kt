package com.example.aifacestudio

import android.content.Context
import android.os.Build
import android.os.Process
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Local-only crash journal. It never uploads photos, metadata or stack traces.
 * The previous Android handler is always invoked after the file write attempt.
 */
internal object CrashLog {
    private const val FILE_NAME = "crash_log.txt"
    private const val MAX_LOG_BYTES = 512L * 1024L
    private val lock = Any()
    @Volatile private var installed = false

    fun install(context: Context) {
        synchronized(lock) {
            if (installed) return
            installed = true
            val app = context.applicationContext
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, error ->
                runCatching {
                    val packageInfo = app.packageManager.getPackageInfo(app.packageName, 0)
                    val version = packageInfo.versionName ?: "unknown"
                    val stack = StringWriter().also { writer ->
                        error.printStackTrace(PrintWriter(writer))
                    }.toString()
                    val entry = formatEntry(
                        timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date()),
                        threadName = thread.name,
                        appVersion = version,
                        device = "${Build.MANUFACTURER} ${Build.MODEL}",
                        stackTrace = stack
                    )
                    synchronized(lock) {
                        val file = File(app.filesDir, FILE_NAME)
                        if (file.exists() && file.length() + entry.toByteArray(Charsets.UTF_8).size > MAX_LOG_BYTES) {
                            file.delete()
                        }
                        file.appendText(entry, Charsets.UTF_8)
                    }
                }
                if (previous != null) previous.uncaughtException(thread, error)
                else {
                    Process.killProcess(Process.myPid())
                    kotlin.system.exitProcess(10)
                }
            }
        }
    }

    internal fun formatEntry(
        timestamp: String,
        threadName: String,
        appVersion: String,
        device: String,
        stackTrace: String
    ): String = buildString {
        appendLine("===== AI Face Studio crash =====")
        appendLine("Time: $timestamp")
        appendLine("App version: $appVersion")
        appendLine("Device: $device")
        appendLine("Thread: $threadName")
        appendLine(stackTrace.trimEnd())
        appendLine()
    }
}
