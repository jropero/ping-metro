package uk.co.ekult.ping

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.util.Log
import java.io.File
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlinx.serialization.Serializable

/** One line of the log; [at] in Unix seconds. */
@Serializable
data class LogLine(val at: Long, val text: String)

/** Lines of text with their time, for at most [keepSecs]. */
class LogFile(private val file: File, private val keepSecs: Long = KEEP_SECS) {
    private var oldest: Long? = null

    /** [now] in Unix seconds. */
    @Synchronized
    fun add(now: Long, text: String, zone: ZoneId = ZoneId.systemDefault()) {
        // Once an hour is enough to drop old lines.
        val first = oldest ?: firstTime().also { oldest = it }
        if (first != null && first < now - keepSecs - 3600) {
            val kept = file.readLines().filter { line -> timeOf(line).let { it != null && it >= now - keepSecs } }
            file.writeText(kept.joinToString("") { "$it\n" })
            oldest = kept.firstOrNull()?.let(::timeOf)
        }
        val time = Instant.ofEpochSecond(now).atZone(zone).toOffsetDateTime()
        file.appendText("$time ${text.replace('\n', ' ')}\n")
        if (oldest == null) oldest = now
    }

    /** Everything from [at] on: other lines may share its second, so that one is included. */
    @Synchronized
    fun since(at: Long): List<LogLine> {
        if (!file.exists()) return emptyList()
        return file.useLines { lines ->
            lines.mapNotNull { line ->
                timeOf(line)?.takeIf { it >= at }?.let { LogLine(it, line.substringAfter(' ')) }
            }.toList()
        }
    }

    private fun firstTime() =
        if (file.exists()) file.useLines { lines -> lines.firstNotNullOfOrNull(::timeOf) } else null

    private fun timeOf(line: String) =
        runCatching { OffsetDateTime.parse(line.substringBefore(' ')).toEpochSecond() }.getOrNull()
}

/**
 * What the app did, to find out later why a report is missing: logcat only goes back an hour or so.
 * Never positions, tokens or what she did with the phone: it is also sent to the server (log.php).
 * Read it with `bash server/log.sh <device>`, or in a debug build with
 * `adb shell run-as uk.co.ekult.ping cat files/log.txt`.
 */
object Diary {
    private var log: LogFile? = null

    fun open(context: Context) {
        log = LogFile(File(context.filesDir, "log.txt"))
        val last = runCatching {
            context.getSystemService(ActivityManager::class.java)
                .getHistoricalProcessExitReasons(null, 0, 1).firstOrNull()
        }.getOrNull()
        val ended = last?.let {
            val at = Instant.ofEpochMilli(it.timestamp).truncatedTo(ChronoUnit.SECONDS)
                .atZone(ZoneId.systemDefault()).toLocalDateTime()
            "$at reason=${it.reason} status=${it.status} ${it.description}"
        }
        note("app started; last ended: ${ended ?: "unknown"}")
    }

    fun since(at: Long): List<LogLine> = runCatching { log?.since(at) }.getOrNull().orEmpty()

    /** Where the app was when it crashed. Not the message of the error: it could quote anything. */
    fun crashed(error: Throwable) = note(
        "crash: " + generateSequence(error) { it.cause }.take(3).joinToString(" / caused by ") { e ->
            e.javaClass.name + " at " + e.stackTrace.take(12).joinToString(" < ")
        }.take(3000),
    )

    fun note(text: String, error: Throwable? = null) {
        if (error == null) Log.i(TAG, text) else Log.e(TAG, text, error)
        // A full disk must not stop the reports.
        runCatching {
            log?.add(System.currentTimeMillis() / 1000, if (error == null) text else "$text: ${error.javaClass.simpleName}")
        }
    }
}

class PingApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        Diary.open(this)
        val usual = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { Diary.crashed(error) }
            usual?.uncaughtException(thread, error)
        }
    }
}
