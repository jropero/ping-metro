package uk.co.ekult.ping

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

    /** No reports at all: phone off, no connection or app killed. */
    data class Gap(override val from: Long, override val to: Long) : Moment
}

data class Day(
    val route: List<Point>,
    /** Stops and gaps, oldest first. */
    val moments: List<Moment>,
    /** Null when the phone sent no step counts. */
    val steps: Long?,
)

private const val STOP_RADIUS_M = 150.0
private const val STOP_MIN_SECS = 10 * 60L
private const val MAX_ACCURACY_M = 100.0

/** [reports] oldest first, as reports.php returns them. */
fun dayOf(reports: List<StoredReport>): Day {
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
    return Day(
        route = located.map { it.second },
        moments = (stopsOf(located) + gaps).sortedBy { it.from },
        steps = stepsOf(reports),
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
    return counts.zipWithNext().sumOf { (a, b) -> if (b >= a) b - a else b }
}

fun metres(a: Point, b: Point): Double {
    val lat1 = Math.toRadians(a.lat)
    val lat2 = Math.toRadians(b.lat)
    val h = sin((lat2 - lat1) / 2).pow(2) +
        cos(lat1) * cos(lat2) * sin(Math.toRadians(b.lon - a.lon) / 2).pow(2)
    return 2 * 6_371_000.0 * asin(sqrt(h.coerceAtMost(1.0)))
}
