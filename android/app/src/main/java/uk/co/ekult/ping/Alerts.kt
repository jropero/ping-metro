package uk.co.ekult.ping

/** Something about the watched phone that is worth a notification. */
enum class Alert { SILENT, LOW_BATTERY, AWAY, CANNOT_CHECK, NOT_USED_TODAY, IDLE }

/** About her use of the phone (see Quiet.kt): never in the log, which goes to the server. */
val USE_ALERTS = setOf(Alert.NOT_USED_TODAY, Alert.IDLE)

private const val BATTERY_FINE = 25
private const val AWAY_M = 200.0
private const val BACK_M = 150.0

/** The viewer's own connection: shorter failures are normal and pass by themselves. */
const val CANNOT_CHECK_AFTER_MS = 60 * 60_000L

/**
 * What is wrong now. [before] is the previous answer: an alert ends a bit later than it starts, so
 * a value moving around the limit does not notify again and again.
 */
fun alertsOf(item: DeviceLatest, now: Long, home: Point?, before: Set<Alert>): Set<Alert> = buildSet {
    val report = item.report
    if (now - report.at > SILENT_AFTER_SECS) add(Alert.SILENT)

    val limit = if (Alert.LOW_BATTERY in before) BATTERY_FINE else LOW_BATTERY
    if (report.battery != null && report.battery < limit && report.plugged != true) add(Alert.LOW_BATTERY)

    // The newest position counts even if later reports had none: indoors that is usual.
    val lat = item.position?.lat
    val lon = item.position?.lon
    if (home != null && lat != null && lon != null) {
        val distance = metres(home, Point(lat, lon))
        val margin = item.position.accuracy ?: 0.0
        val away = if (Alert.AWAY in before) distance > BACK_M else distance > AWAY_M + margin
        if (away) add(Alert.AWAY)
    }
}

fun alertText(alert: Alert, item: DeviceLatest?, now: Long): String = when (alert) {
    Alert.SILENT -> "El móvil no envía datos desde ${agoText(now - (item?.report?.at ?: now))}. " +
        "Puede estar apagado, sin conexión o con las notificaciones de Ping desactivadas."
    Alert.LOW_BATTERY -> "Le queda un ${item?.report?.battery} % de batería y no está cargando."
    Alert.AWAY -> "El móvil está fuera de casa."
    Alert.CANNOT_CHECK -> "No se puede consultar el servidor. Ahora mismo no recibirás avisos."
    // Normally useAlertText, which knows since when.
    Alert.NOT_USED_TODAY, Alert.IDLE -> "Hace tiempo que nadie usa ni mueve el móvil."
}
