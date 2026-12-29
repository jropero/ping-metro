package uk.co.ekult.ping

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One report, with the field names ping.php expects (see README.md). */
@Serializable
data class Report(
    val device: String,
    val id: String,
    /** Unix time in seconds. */
    val at: Long,
    val lat: Double? = null,
    val lon: Double? = null,
    val accuracy: Float? = null,
    val battery: Int? = null,
    val charging: Boolean? = null,
    val steps: Long? = null,
    val plugged: Boolean? = null,
    /** The rest covers the time since the previous report. */
    val moved: Boolean? = null,
    val unlocks: Int? = null,
    @SerialName("screen_secs") val screenSecs: Long? = null,
    /** Of the app: shows which phone still needs an update. */
    val version: Long? = null,
    /** See [Knock]. */
    val knock: Int? = null,
    @SerialName("knock_at") val knockAt: Long? = null,
    /** See [Motion]; missing when the accelerometer was not read. */
    @SerialName("motion_secs") val motionSecs: Long? = null,
    @SerialName("motion_avg") val motionAvg: Int? = null,
    @SerialName("motion_peak") val motionPeak: Int? = null,
    val jolts: Int? = null,
) {
    fun toJson(): String = json.encodeToString(serializer(), this)

    private companion object {
        @OptIn(ExperimentalSerializationApi::class)
        val json = Json { explicitNulls = false }
    }
}

private val DEVICE_NAME = Regex("[a-z0-9-]{1,32}")

fun isValidDeviceName(name: String) = DEVICE_NAME.matches(name)
