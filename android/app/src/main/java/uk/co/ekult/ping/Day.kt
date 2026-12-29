package uk.co.ekult.ping

import java.time.Instant
import java.time.ZoneId
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

data class Point(val lat: Double, val lon: Double)

sealed interface Moment {
    val from: Long
    val to: Long

    /** Stayed around one place. */
    data class Stop(override val from: Long, override val to: Long, val center: Point) : Moment

    /** A hard knock and then stillness (on trial). */
    data class Hit(override val from: Long, val mg: Int) : Moment {
        override val to get() = from
    }

    /** No reports at all: phone off, no connection or app killed. */
    data class Gap(override val from: Long, override val to: Long) : Moment
}

data class Day(
    val route: List<Point>,
    /** Stops, gaps and knocks, oldest first. */
    val moments: List<Moment>,
    /** Null when the phone sent no step counts. */
    val steps: Long?,
    val activity: DayActivity?,
    /** Null when the accelerometer was not read, or the app is older than 0.11. */
    val motion: Motion? = null,
    /** The hardest reading of each hour, in thousandths of g: 0 if not measured, null without reports. */
    val peakHours: List<Int?> = emptyList(),
)

/** Times are those of the report that showed it, so up to 5 minutes late. */
data class DayActivity(
    /** First time the phone was unlocked and used after 5:00; she may still be in bed. */
    val firstUse: Long?,
    /** First time it was carried or put on the charger (in the living room) after 5:00. */
    val up: Long?,
    val lastUse: Long?,
    /** One per hour of the day. */
    val hours: List<Hour>,
)

/** [active] of [reports] showed use, steps or movement. No reports is unknown, not quiet. */
data class Hour(val reports: Int, val active: Int)

private const val STOP_RADIUS_M = 150.0
private const val STOP_MIN_SECS = 10 * 60L
private const val MAX_ACCURACY_M = 100.0

/** Before this hour, a trip to the bathroom is not getting up. */
const val MORNING_HOUR = 5
private const val UP_STEPS = 20L

/** [reports] oldest first, as reports.php returns them. */
fun dayOf(reports: List<StoredReport>, zone: ZoneId): Day {
    // Vaguer positions (cell towers) would draw jumps that never happened.
    val located = reports.mapNotNull { report ->
        if (report.lat == null || report.lon == null || (report.accuracy ?: 0.0) > MAX_ACCURACY_M) {
            null
        } else {
            report.at to Point(report.lat, report.lon)
        }
    }
    val gaps = reports.zipWithNext()
        .filter { (a, b) -> b.at - a.at > SILENT_AFTER_SECS }
        .map { (a, b) -> Moment.Gap(a.at, b.at) }
    val hits = reports.mapNotNull { report -> report.knock?.let { Moment.Hit(report.knockAt ?: report.at, it) } }
    return Day(
        route = located.map { it.second },
        moments = (stopsOf(located) + gaps + hits).sortedBy { it.from },
        steps = stepsOf(reports),
        activity = activityOf(reports, zone),
        motion = motionOf(reports),
        peakHours = if (reports.isEmpty()) emptyList() else peakHoursOf(reports, zone),
    )
}

private class Cluster(val from: Long, var to: Long, var center: Point, var size: Int)

private fun stopsOf(located: List<Pair<Long, Point>>): List<Moment.Stop> {
    val clusters = mutableListOf<Cluster>()
    for ((at, point) in located) {
        val last = clusters.lastOrNull()
        val beforeLast = clusters.getOrNull(clusters.size - 2)
        when {
            last != null && metres(last.center, point) <= STOP_RADIUS_M -> last.add(at, point)
            // One stray fix in the middle of a stop does not end it.
            last?.size == 1 && beforeLast != null && beforeLast.size > 1 &&
                metres(beforeLast.center, point) <= STOP_RADIUS_M -> {
                clusters.removeAt(clusters.lastIndex)
                beforeLast.add(at, point)
            }
            else -> clusters += Cluster(at, at, point, 1)
        }
    }
    return clusters.filter { it.to - it.from >= STOP_MIN_SECS }
        .map { Moment.Stop(it.from, it.to, it.center) }
}

private fun Cluster.add(at: Long, point: Point) {
    center = Point(
        (center.lat * size + point.lat) / (size + 1),
        (center.lon * size + point.lon) / (size + 1),
    )
    size++
    to = at
}

/** The counter runs since the last reboot, so only its increases count. */
private fun stepsOf(reports: List<StoredReport>): Long? {
    val counts = reports.mapNotNull { it.steps }
    if (counts.isEmpty()) return null
    return counts.zipWithNext().sumOf { (a, b) -> stepsBetween(a, b) }
}

private fun stepsBetween(before: Long, after: Long) = if (after >= before) after - before else after

/** The whole day as one: the average counts each report for the time it measured. */
private fun motionOf(reports: List<StoredReport>): Motion? {
    val measured = reports.filter { (it.motionSecs ?: 0) > 0 }
    if (measured.isEmpty()) return null
    val secs = measured.sumOf { it.motionSecs ?: 0 }
    return Motion(
        secs = secs,
        average = (measured.sumOf { (it.motionSecs ?: 0) * (it.motionAvg ?: 0) } / secs).toInt(),
        peak = measured.maxOf { it.motionPeak ?: 0 },
        jolts = measured.sumOf { it.jolts ?: 0 },
    )
}

private fun peakHoursOf(reports: List<StoredReport>, zone: ZoneId): List<Int?> {
    val peaks = arrayOfNulls<Int>(24)
    for (report in reports) {
        val hour = Instant.ofEpochSecond(report.at).atZone(zone).hour
        peaks[hour] = maxOf(peaks[hour] ?: 0, report.motionPeak ?: 0)
    }
    return peaks.toList()
}

/** Null when no report says anything about use (sent by the first version of the app). */
private fun activityOf(reports: List<StoredReport>, zone: ZoneId): DayActivity? {
    if (reports.none { it.unlocks != null }) return null
    var firstUse: Long? = null
    var up: Long? = null
    var lastUse: Long? = null
    val seen = IntArray(24)
    val active = IntArray(24)
    var lastSteps: Long? = null
    var wasPlugged: Boolean? = null
    for (report in reports) {
        val hour = Instant.ofEpochSecond(report.at).atZone(zone).hour
        val steps = report.steps?.let { now -> lastSteps?.let { stepsBetween(it, now) } } ?: 0
        val used = (report.unlocks ?: 0) > 0 || (report.screenSecs ?: 0) > 0
        val pluggedIn = report.plugged == true && wasPlugged == false
        if (used) lastUse = report.at
        if (hour >= MORNING_HOUR) {
            if (used && firstUse == null) firstUse = report.at
            if ((steps >= UP_STEPS || pluggedIn) && up == null) up = report.at
        }
        seen[hour]++
        if (used || steps > 0 || report.moved == true || pluggedIn) active[hour]++
        lastSteps = report.steps ?: lastSteps
        wasPlugged = report.plugged ?: wasPlugged
    }
    return DayActivity(firstUse, up, lastUse, List(24) { Hour(seen[it], active[it]) })
}

fun metres(a: Point, b: Point): Double {
    val lat1 = Math.toRadians(a.lat)
    val lat2 = Math.toRadians(b.lat)
    val h = sin((lat2 - lat1) / 2).pow(2) +
        cos(lat1) * cos(lat2) * sin(Math.toRadians(b.lon - a.lon) / 2).pow(2)
    return 2 * 6_371_000.0 * asin(sqrt(h.coerceAtMost(1.0)))
}
