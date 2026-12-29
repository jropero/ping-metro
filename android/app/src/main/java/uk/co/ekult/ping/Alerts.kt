package uk.co.ekult.ping

/** Something about a watched phone that is worth a notification. */
enum class Alert { SILENT, LOW_BATTERY, AWAY, CANNOT_CHECK, NOT_USED_TODAY, IDLE, STOPPED_OUT }

/** About her use of the phone (see Quiet.kt): never in the log, which goes to the server. */
val USE_ALERTS = setOf(Alert.NOT_USED_TODAY, Alert.IDLE, Alert.STOPPED_OUT)

/** Minutes without reports before the alert; set in the app for each phone. */
val SILENT_CHOICES = listOf(20, 30, 45, 60, 90, 120, 180, 240)
const val USUAL_SILENT_MINUTES = 30

private const val BATTERY_FINE = 25
/** She may live in two places. */
const val MAX_HOMES = 2
private const val AWAY_M = 200.0
private const val BACK_M = 150.0

/** The viewer's own connection: shorter failures are normal and pass by themselves. */
const val CANNOT_CHECK_AFTER_MS = 60 * 60_000L

/**
 * What is wrong now. [before] is the previous answer: an alert ends a bit later than it starts, so
 * a value moving around the limit does not notify again and again.
 */
fun alertsOf(
    item: DeviceLatest, now: Long, homes: List<Point>, before: Set<Alert>, silentMinutes: Int = USUAL_SILENT_MINUTES,
): Set<Alert> = buildSet {
    val report = item.report
    if (now - report.at > silentMinutes * 60L) add(Alert.SILENT)

    val limit = if (Alert.LOW_BATTERY in before) BATTERY_FINE else LOW_BATTERY
    if (report.battery != null && report.battery < limit && report.plugged != true) add(Alert.LOW_BATTERY)

    // The newest position counts even if later reports had none: indoors that is usual.
    val lat = item.position?.lat
    val lon = item.position?.lon
    if (homes.isNotEmpty() && lat != null && lon != null) {
        val distance = homes.minOf { metres(it, Point(lat, lon)) }
        val margin = item.position.accuracy ?: 0.0
        val away = if (Alert.AWAY in before) distance > BACK_M else distance > AWAY_M + margin
        if (away) add(Alert.AWAY)
    }
}

/** [time]: of the knock, as text. */
fun knockText(knock: Knock, time: String) = "A las $time, y después quieto (${strengthText(knock.mg)}). " +
    "Puede ser una caída, o que se haya caído el móvil. Pregúntale."

/** One notification per knock, and none for one already dismissed in the app. */
fun isNewKnock(knock: Knock?, notified: Long, seen: Long?): Boolean =
    knock != null && knock.at > maxOf(notified, seen ?: 0)

/** How the homes of one phone are kept: SharedPreferences has no Double, and Float is metres off. */
fun homesText(homes: List<Point>): String = homes.joinToString(";") { "${it.lat},${it.lon}" }

fun homesOf(text: String?): List<Point> = text.orEmpty().split(";").mapNotNull { home ->
    val (lat, lon) = home.split(",").map { it.toDoubleOrNull() }.takeIf { it.size == 2 } ?: return@mapNotNull null
    if (lat == null || lon == null) null else Point(lat, lon)
}

/** Which home a position is at, or null. */
fun homeAt(homes: List<Point>, at: Point): Int? =
    homes.indices.minByOrNull { metres(homes[it], at) }?.takeIf { metres(homes[it], at) <= AWAY_M }

fun alertText(alert: Alert, item: DeviceLatest?, now: Long): String = when (alert) {
    Alert.SILENT -> "El móvil no envía datos desde ${agoText(now - (item?.report?.at ?: now))}. " +
        "Puede estar apagado, sin conexión o con las notificaciones de Ping desactivadas."
    Alert.LOW_BATTERY -> "Le queda un ${item?.report?.battery} % de batería y no está cargando."
    Alert.AWAY -> "El móvil está fuera de casa."
    Alert.CANNOT_CHECK -> "No se puede consultar el servidor. Ahora mismo no recibirás avisos."
    // Normally useAlertText, which knows since when.
    Alert.NOT_USED_TODAY, Alert.IDLE, Alert.STOPPED_OUT -> "Hace tiempo que nadie usa ni mueve el móvil."
}
