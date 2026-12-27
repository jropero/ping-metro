package uk.co.ekult.ping

import java.time.Instant
import java.time.ZoneId

/** When a phone that nobody touches is worth an alert; set in the app. */
data class UseLimits(
    val on: Boolean = true,
    /** Minutes after midnight. */
    val morning: Int = 10 * 60 + 30,
    val idleHours: Int = 5,
    /** On trial. */
    val stoppedOut: Boolean = true,
)

fun limitsText(limits: UseLimits) =
    listOf(limits.on, limits.morning, limits.idleHours, limits.stoppedOut).joinToString(",")

fun limitsOf(text: String?): UseLimits? {
    val parts = text.orEmpty().split(",").takeIf { it.size == 4 } ?: return null
    return UseLimits(
        parts[0].toBooleanStrictOrNull() ?: return null, parts[1].toIntOrNull() ?: return null,
        parts[2].toIntOrNull() ?: return null, parts[3].toBooleanStrictOrNull() ?: return null,
    )
}

val MORNING_CHOICES = 7 * 60..14 * 60
const val MORNING_STEP = 30
val IDLE_CHOICES = 2..12

/** Away from home and nobody touches the phone. */
const val STOPPED_OUT_MINUTES = 45

/** New "idle" alerts only between these hours: at night a quiet phone is normal. */
private val DAYTIME = 9..21

/**
 * Nobody has touched the phone since [since]. If not [known], that is only where the reports begin.
 * [missing]: some of the time since then has no reports, so it could have been used.
 */
data class Quiet(val since: Long, val known: Boolean, val missing: Boolean)

/**
 * Looks for the last sign that someone used, moved, carried, plugged in or unplugged the phone.
 * [reports] oldest first, from [lastSign] on if one is known. Null when they say nothing about use.
 */
fun quietOf(reports: List<StoredReport>, lastSign: Long?): Quiet? {
    if (reports.none { it.unlocks != null }) return null
    var sign = lastSign
    var steps: Long? = null
    var plugged: Boolean? = null
    for (report in reports) {
        val touched = (report.unlocks ?: 0) > 0 || (report.screenSecs ?: 0) > 0 || report.moved == true ||
            (report.steps != null && steps != null && report.steps != steps) ||
            (report.plugged != null && plugged != null && report.plugged != plugged)
        if (touched) sign = maxOf(sign ?: 0, report.at)
        steps = report.steps ?: steps
        plugged = report.plugged ?: plugged
    }
    val since = sign ?: reports.first().at
    val missing = (listOf(since) + reports.map { it.at }.filter { it > since })
        .zipWithNext().any { (a, b) -> b - a > SILENT_AFTER_SECS }
    return Quiet(since, known = sign != null, missing)
}

/**
 * [until]: the newest report, as later than that nothing is known. An alert stays until the phone is
 * touched, also through the night; "not used today" takes over from "idle" the next morning.
 */
fun useAlertsOf(
    quiet: Quiet, until: Long, limits: UseLimits, before: Set<Alert>, zone: ZoneId, away: Boolean = false,
): Set<Alert> {
    val local = Instant.ofEpochSecond(until).atZone(zone)
    val day = if (local.hour < MORNING_HOUR) local.toLocalDate().minusDays(1) else local.toLocalDate()
    val touchedToday = quiet.since >= day.atTime(MORNING_HOUR, 0).atZone(zone).toEpochSecond()
    val late = local.hour >= MORNING_HOUR && local.hour * 60 + local.minute >= limits.morning
    val idle = until - quiet.since >= limits.idleHours * 3600L
    val stopped = limits.stoppedOut && away && until - quiet.since >= STOPPED_OUT_MINUTES * 60 &&
        (Alert.STOPPED_OUT in before || local.hour in DAYTIME)
    val unused = when {
        !limits.on -> emptySet()
        !touchedToday && (late || Alert.NOT_USED_TODAY in before) -> setOf(Alert.NOT_USED_TODAY)
        idle && (Alert.IDLE in before || touchedToday && local.hour in DAYTIME) -> setOf(Alert.IDLE)
        else -> emptySet()
    }
    return if (stopped) unused + Alert.STOPPED_OUT else unused
}

fun useAlertText(alert: Alert, quiet: Quiet, now: Long, zone: ZoneId): String {
    val at = Instant.ofEpochSecond(quiet.since).atZone(zone)
    val days = at.toLocalDate().until(Instant.ofEpochSecond(now).atZone(zone).toLocalDate()).days
    val day = when (days) {
        0 -> "hoy"
        1 -> "ayer"
        else -> "hace $days días"
    }
    val last = if (quiet.known) " Última vez: $day a las %d:%02d.".format(at.hour, at.minute) else ""
    val time = durationText(now - quiet.since)
    val what = when (alert) {
        Alert.NOT_USED_TODAY -> "Hoy nadie ha usado ni movido el móvil."
        Alert.STOPPED_OUT -> "El móvil está fuera de casa y nadie lo usa ni lo mueve desde hace $time."
        else -> "Nadie usa ni mueve el móvil desde hace $time."
    }
    return what + last + if (quiet.missing) " Faltan datos de parte de ese tiempo." else ""
}

fun timeText(minutes: Int) = "%d:%02d".format(minutes / 60, minutes % 60)
