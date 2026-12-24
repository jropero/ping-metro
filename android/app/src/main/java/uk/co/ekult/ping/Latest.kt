package uk.co.ekult.ping

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A report as reports.php returns it. */
@Serializable
data class StoredReport(
    /** Unix time in seconds. */
    val at: Long,
    val lat: Double? = null,
    val lon: Double? = null,
    val accuracy: Double? = null,
    val battery: Int? = null,
    val charging: Boolean? = null,
    val steps: Long? = null,
)

@Serializable
data class DeviceLatest(
    val device: String,
    val report: StoredReport,
    /** The newest report that has a position; older than [report] when there was no fix since. */
    val position: StoredReport? = null,
)

@Serializable
data class Latest(
    /** The server's clock, Unix seconds. */
    val now: Long,
    val latest: List<DeviceLatest>,
) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun parse(text: String): Latest = json.decodeFromString(serializer(), text)
    }
}

/** Four missed reports. */
const val SILENT_AFTER_SECS = 20 * 60L
const val LOW_BATTERY = 20

fun agoText(seconds: Long): String {
    val minutes = seconds / 60
    val hours = minutes / 60
    val days = hours / 24
    return when {
        minutes < 1 -> "ahora mismo"
        hours < 1 -> "hace $minutes min"
        days < 1 -> if (minutes % 60 == 0L) "hace $hours h" else "hace $hours h ${minutes % 60} min"
        days == 1L -> "hace 1 día"
        else -> "hace $days días"
    }
}

fun batteryText(report: StoredReport): String? = report.battery?.let {
    "Batería: $it %" + if (report.charging == true) ", cargando" else ""
}

/** Opens the maps app with a pin on the position. */
fun mapUri(lat: Double, lon: Double, label: String) = "geo:$lat,$lon?q=$lat,$lon($label)"
