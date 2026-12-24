package uk.co.ekult.ping

import java.io.File

/** Nothing is kept longer than 7 days, here or on the server. */
const val KEEP_SECS = 7 * 86_400L

/** Reports waiting to be sent, one JSON file each, so they survive a restart. */
class ReportQueue(private val dir: File, private val keepSecs: Long = KEEP_SECS) {

    fun add(report: Report) {
        dir.mkdirs()
        val name = "%012d-%s".format(report.at, report.id)
        val partial = File(dir, "$name.tmp")
        partial.writeText(report.toJson())
        check(partial.renameTo(File(dir, "$name.json"))) { "could not queue the report" }
        // The server would delete these on arrival anyway.
        val oldest = "%012d".format((report.at - keepSecs).coerceAtLeast(0))
        pending().filter { it.name < oldest }.forEach { it.delete() }
    }

    /** Oldest first. */
    fun pending(): List<File> =
        dir.listFiles { file -> file.name.endsWith(".json") }.orEmpty().sortedBy { it.name }

    val size: Int get() = pending().size
}

enum class SendResult { STORED, REJECTED, BAD_TOKEN, UNREACHABLE }

/** ping.php's answers: 400 and 413 fail again on a retry; anything unknown is worth retrying. */
fun sendResultOf(status: Int): SendResult = when (status) {
    200 -> SendResult.STORED
    400, 413 -> SendResult.REJECTED
    401 -> SendResult.BAD_TOKEN
    else -> SendResult.UNREACHABLE
}

/**
 * Sends everything waiting, oldest first, and returns the last result (null if nothing waited).
 * Stops at the first failure that a later retry could fix, keeping that report and the rest.
 */
fun ReportQueue.drain(send: (String) -> SendResult): SendResult? {
    var last: SendResult? = null
    for (file in pending()) {
        last = send(file.readText())
        when (last) {
            SendResult.STORED, SendResult.REJECTED -> file.delete()
            SendResult.BAD_TOKEN, SendResult.UNREACHABLE -> return last
        }
    }
    return last
}
