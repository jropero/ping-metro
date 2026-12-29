package uk.co.ekult.ping

import kotlinx.serialization.SerialName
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
    val plugged: Boolean? = null,
    val moved: Boolean? = null,
    val unlocks: Int? = null,
    @SerialName("screen_secs") val screenSecs: Long? = null,
    val version: Long? = null,
    val knock: Int? = null,
    @SerialName("knock_at") val knockAt: Long? = null,
    @SerialName("motion_secs") val motionSecs: Long? = null,
    @SerialName("motion_avg") val motionAvg: Int? = null,
    @SerialName("motion_peak") val motionPeak: Int? = null,
    val jolts: Int? = null,
)

@Serializable
data class DeviceLatest(
    val device: String,
    val report: StoredReport,
    /** The newest report that has a position; older than [report] when there was no fix since. */
    val position: StoredReport? = null,
    /** The newest of the last 24 hours. */
    val knock: Knock? = null,
)

/** A phone that accepted its invitation but has not sent anything yet. */
@Serializable
data class PendingSetup(val device: String, val step: String, val at: Long)

@Serializable
data class Latest(
    /** The server's clock, Unix seconds. */
    val now: Long,
    val latest: List<DeviceLatest>,
    val setup: List<PendingSetup> = emptyList(),
) {
    companion object {
        fun parse(text: String): Latest = json.decodeFromString(serializer(), text)
    }
}

@Serializable
private data class History(val reports: List<StoredReport>)

fun parseHistory(text: String): List<StoredReport> =
    json.decodeFromString(History.serializer(), text).reports

private val json = Json { ignoreUnknownKeys = true }

/** Four missed reports. */
const val SILENT_AFTER_SECS = 20 * 60L
const val LOW_BATTERY = 20

fun agoText(seconds: Long): String {
    val minutes = seconds / 60
    val days = minutes / (24 * 60)
    return when {
        minutes < 1 -> "ahora mismo"
        days < 1 -> "hace ${durationText(seconds)}"
        days == 1L -> "hace 1 día"
        else -> "hace $days días"
    }
}

fun durationText(seconds: Long): String {
    val hours = seconds / 3600
    val minutes = seconds / 60 % 60
    return when {
        hours == 0L -> "$minutes min"
        minutes == 0L -> "$hours h"
        else -> "$hours h $minutes min"
    }
}

/** [StoredReport.charging] turns false on the charger once full; it only helps when plugged is unknown. */
val StoredReport.onCharger: Boolean get() = plugged ?: charging ?: false

/** Opens the maps app with a pin on the position. */
fun mapUri(lat: Double, lon: Double, label: String) = "geo:$lat,$lon?q=$lat,$lon($label)"
