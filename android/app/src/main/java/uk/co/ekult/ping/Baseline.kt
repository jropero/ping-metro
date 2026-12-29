package uk.co.ekult.ping

import java.time.Instant
import java.time.ZoneId
import kotlin.math.ceil

/** Fewer days than this may miss her usual week. */
const val BASELINE_DAYS = 5

/**
 * What is normal for one phone while it is carried, in thousandths of g as in [Motion]. Each report (5 minutes)
 * counts once. "Usual" is the middle one, "high" the one that only 1 in 20 goes over.
 * Worked out when asked from the reports the server still has, and never stored: nothing outlives 7 days.
 */
data class Baseline(
    /** Days with something measured. */
    val days: Int,
    val secs: Long,
    val usualAverage: Int,
    val highAverage: Int,
    val usualPeak: Int,
    val highPeak: Int,
    val maxPeak: Int,
    val jolts: Int,
)

/** Null when nothing was measured. */
fun baselineOf(reports: List<StoredReport>, zone: ZoneId): Baseline? {
    val measured = reports.filter { (it.motionSecs ?: 0) > 0 }
    if (measured.isEmpty()) return null
    val averages = measured.mapNotNull { it.motionAvg }.sorted()
    val peaks = measured.mapNotNull { it.motionPeak }.sorted()
    return Baseline(
        days = measured.map { Instant.ofEpochSecond(it.at).atZone(zone).toLocalDate() }.distinct().size,
        secs = measured.sumOf { it.motionSecs ?: 0 },
        usualAverage = averages.share(0.5),
        highAverage = averages.share(0.95),
        usualPeak = peaks.share(0.5),
        highPeak = peaks.share(0.95),
        maxPeak = peaks.share(1.0),
        jolts = measured.sumOf { it.jolts ?: 0 },
    )
}

/** Of a sorted list, the value that [part] of them do not go over. */
private fun List<Int>.share(part: Double): Int = getOrElse(ceil(size * part).toInt() - 1) { 0 }
