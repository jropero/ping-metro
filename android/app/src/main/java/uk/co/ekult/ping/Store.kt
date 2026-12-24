package uk.co.ekult.ping

import android.content.Context
import androidx.core.content.edit
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

const val TAG = "PingMetro"

enum class Role { SEND, VIEW }

data class PingState(
    /** Which screen this phone shows; null until chosen. Sending does not depend on it. */
    val role: Role?,
    val readToken: String,
    /** The phone this one gets alerts about. */
    val watched: String?,
    /** Where the watched phone lives. */
    val home: Point?,
    val enabled: Boolean,
    val device: String,
    val token: String,
    /** Unix time in milliseconds, 0 = never. */
    val lastSentAt: Long,
    val lastHadPosition: Boolean,
    val problem: String?,
    val pending: Int,
)

/** Settings and last results, kept in SharedPreferences and shared by the service and the screen. */
class Store private constructor(context: Context) {
    private val prefs = context.getSharedPreferences("ping", Context.MODE_PRIVATE)
    val queue = ReportQueue(File(context.filesDir, "queue"))

    private val mutableState = MutableStateFlow(read())
    val state: StateFlow<PingState> = mutableState.asStateFlow()

    fun configure(device: String, token: String) = update {
        putString("device", device)
        putString("token", token)
    }

    fun setRole(role: Role) = update { putString("role", role.name) }

    fun setReadToken(token: String) = update { putString("readToken", token) }

    /** Starts from nothing: what was wrong with another phone says nothing about this one. */
    fun watch(device: String?) = update {
        if (device == null) remove("watched") else putString("watched", device)
        listOf("alerts", "homeLat", "homeLon").forEach { remove(it) }
        putLong("lastCheckAt", System.currentTimeMillis())
    }

    /** As text: SharedPreferences has no Double, and Float is metres off. */
    fun setHome(home: Point) = update {
        putString("homeLat", home.lat.toString())
        putString("homeLon", home.lon.toString())
    }

    val activeAlerts: Set<Alert>
        get() = prefs.getStringSet("alerts", null).orEmpty()
            .mapNotNull { name -> Alert.entries.find { it.name == name } }.toSet()

    /** Last time the server answered an alert check, Unix milliseconds. */
    val lastCheckAt: Long get() = prefs.getLong("lastCheckAt", 0)

    fun checked(alerts: Set<Alert>, reached: Boolean) = update {
        putStringSet("alerts", alerts.map { it.name }.toSet())
        if (reached) putLong("lastCheckAt", System.currentTimeMillis())
    }

    fun setEnabled(enabled: Boolean) = update {
        putBoolean("enabled", enabled)
        if (!enabled) remove("problem")
    }

    fun sent(hadPosition: Boolean) = update {
        putLong("lastSentAt", System.currentTimeMillis())
        putBoolean("lastHadPosition", hadPosition)
        remove("problem")
    }

    fun failed(problem: String) = update { putString("problem", problem) }

    @Synchronized
    private fun update(change: android.content.SharedPreferences.Editor.() -> Unit) {
        prefs.edit(action = change)
        mutableState.value = read()
    }

    private fun readHome(): Point? {
        val lat = prefs.getString("homeLat", null)?.toDoubleOrNull() ?: return null
        val lon = prefs.getString("homeLon", null)?.toDoubleOrNull() ?: return null
        return Point(lat, lon)
    }

    private fun read() = PingState(
        role = Role.entries.find { it.name == prefs.getString("role", null) },
        readToken = prefs.getString("readToken", null).orEmpty(),
        watched = prefs.getString("watched", null),
        home = readHome(),
        enabled = prefs.getBoolean("enabled", false),
        device = prefs.getString("device", null).orEmpty(),
        token = prefs.getString("token", null).orEmpty(),
        lastSentAt = prefs.getLong("lastSentAt", 0),
        lastHadPosition = prefs.getBoolean("lastHadPosition", false),
        problem = prefs.getString("problem", null),
        pending = queue.size,
    )

    companion object {
        @Volatile
        private var instance: Store? = null

        fun get(context: Context): Store = instance ?: synchronized(this) {
            instance ?: Store(context.applicationContext).also { instance = it }
        }
    }
}
