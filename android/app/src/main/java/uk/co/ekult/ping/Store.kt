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
    val homes: List<Point>,
    val enabled: Boolean,
    val device: String,
    val token: String,
    /** Unix time in milliseconds, 0 = never. */
    val lastSentAt: Long,
    val lastHadPosition: Boolean,
    val problem: String?,
    val pending: Int,
    /** An installation link not answered yet. */
    val invite: Invite?,
    /** Set up by a link for sending only: the viewer is not offered. */
    val sendOnly: Boolean,
    /** Agreed to share; sending starts by itself once the permissions are given. */
    val startWhenReady: Boolean,
    val useLimits: UseLimits,
    /** The last knock dismissed from the main page, by phone. */
    val seenKnocks: Map<String, Long>,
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

    /** Opening a link again after it worked just opens the app. */
    fun invited(invite: Invite) {
        if (invite.code == prefs.getString("claimedCode", null)) return
        update {
            // The same key on every try: the server may have stored it although its answer was lost.
            if (invite.code != prefs.getString("inviteCode", null)) putString("inviteKey", newKey())
            putString("inviteCode", invite.code)
            putString("inviteName", invite.name)
            putBoolean("inviteViewer", invite.viewer)
        }
    }

    val inviteKey: String get() = prefs.getString("inviteKey", null).orEmpty()

    fun dismissInvite() = update { forgetInvite() }

    fun claimed(invite: Invite, device: String) {
        // The new key only sends as [device].
        if (device != state.value.device) queue.pending().forEach { it.delete() }
        update {
            putString("device", device)
            putString("token", inviteKey)
            putString("role", Role.SEND.name)
            putString("claimedCode", invite.code)
            putBoolean("sendOnly", !invite.viewer)
            putBoolean("startWhenReady", true)
            forgetInvite()
        }
    }

    private fun android.content.SharedPreferences.Editor.forgetInvite() =
        listOf("inviteCode", "inviteName", "inviteKey", "inviteViewer").forEach { remove(it) }

    fun setRole(role: Role) = update { putString("role", role.name) }

    fun setReadToken(token: String) = update { putString("readToken", token) }

    /** Starts from nothing: what was wrong with another phone says nothing about this one. */
    fun watch(device: String?) = update {
        if (device == null) remove("watched") else putString("watched", device)
        listOf("alerts", "homeLat", "homeLon", "home2Lat", "home2Lon", "lastSign", "notifiedKnock").forEach { remove(it) }
        putLong("lastCheckAt", System.currentTimeMillis())
    }

    /** As text: SharedPreferences has no Double, and Float is metres off. */
    fun setHomes(homes: List<Point>) = update {
        HOME_KEYS.forEachIndexed { i, (lat, lon) ->
            val home = homes.getOrNull(i)
            if (home == null) {
                remove(lat)
                remove(lon)
            } else {
                putString(lat, home.lat.toString())
                putString(lon, home.lon.toString())
            }
        }
    }

    val activeAlerts: Set<Alert>
        get() = prefs.getStringSet("alerts", null).orEmpty()
            .mapNotNull { name -> Alert.entries.find { it.name == name } }.toSet()

    /** Last time the watched phone was touched, Unix seconds. Nothing older than 7 days is kept. */
    var lastSign: Long?
        get() = prefs.getLong("lastSign", 0).takeIf { it > System.currentTimeMillis() / 1000 - KEEP_SECS }
        set(at) = prefs.edit { if (at == null) remove("lastSign") else putLong("lastSign", at) }

    /** Time of the last knock of the watched phone that was notified. */
    var notifiedKnock: Long
        get() = prefs.getLong("notifiedKnock", 0)
        set(at) = prefs.edit { putLong("notifiedKnock", at) }

    fun knockSeen(device: String, knock: Knock) = update { putLong("$SEEN_KNOCK$device", knock.at) }

    fun setUseLimits(limits: UseLimits) = update {
        putBoolean("useAlerts", limits.on)
        putInt("useMorning", limits.morning)
        putInt("useIdleHours", limits.idleHours)
        putBoolean("stoppedOut", limits.stoppedOut)
    }

    /** The problem she was last told about, and when. */
    var lastHelp: Pair<String, Long>?
        get() = prefs.getString("help", null)?.let { it to prefs.getLong("helpAt", 0) }
        set(help) = prefs.edit {
            if (help == null) remove("help") else putString("help", help.first)
            putLong("helpAt", help?.second ?: 0)
        }

    /** The last second of the log the server has. */
    var logSentUpTo: Long
        get() = prefs.getLong("logSentUpTo", 0)
        set(at) = prefs.edit { putLong("logSentUpTo", at) }

    /** Last time the server answered an alert check, Unix milliseconds. */
    val lastCheckAt: Long get() = prefs.getLong("lastCheckAt", 0)

    fun checked(alerts: Set<Alert>, reached: Boolean) = update {
        putStringSet("alerts", alerts.map { it.name }.toSet())
        if (reached) putLong("lastCheckAt", System.currentTimeMillis())
    }

    fun setEnabled(enabled: Boolean) = update {
        putBoolean("enabled", enabled)
        remove("startWhenReady")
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

    private fun readHomes(): List<Point> = HOME_KEYS.mapNotNull { (latKey, lonKey) ->
        val lat = prefs.getString(latKey, null)?.toDoubleOrNull()
        val lon = prefs.getString(lonKey, null)?.toDoubleOrNull()
        if (lat == null || lon == null) null else Point(lat, lon)
    }

    private fun read() = PingState(
        role = Role.entries.find { it.name == prefs.getString("role", null) },
        readToken = prefs.getString("readToken", null).orEmpty(),
        watched = prefs.getString("watched", null),
        homes = readHomes(),
        enabled = prefs.getBoolean("enabled", false),
        device = prefs.getString("device", null).orEmpty(),
        token = prefs.getString("token", null).orEmpty(),
        lastSentAt = prefs.getLong("lastSentAt", 0),
        lastHadPosition = prefs.getBoolean("lastHadPosition", false),
        problem = prefs.getString("problem", null),
        pending = queue.size,
        invite = inviteOf(
            prefs.getString("inviteCode", null),
            prefs.getString("inviteName", null),
            if (prefs.getBoolean("inviteViewer", false)) "1" else null,
        ),
        sendOnly = prefs.getBoolean("sendOnly", false),
        startWhenReady = prefs.getBoolean("startWhenReady", false),
        seenKnocks = prefs.all.filterKeys { it.startsWith(SEEN_KNOCK) }
            .mapNotNull { (key, at) -> (at as? Long)?.let { key.removePrefix(SEEN_KNOCK) to it } }.toMap(),
        useLimits = UseLimits().let {
            UseLimits(
                prefs.getBoolean("useAlerts", it.on),
                prefs.getInt("useMorning", it.morning),
                prefs.getInt("useIdleHours", it.idleHours),
                prefs.getBoolean("stoppedOut", it.stoppedOut),
            )
        },
    )

    companion object {
        private const val SEEN_KNOCK = "seenKnock-"

        /** The first one keeps the names it had when there was only one. */
        private val HOME_KEYS = listOf("homeLat" to "homeLon", "home2Lat" to "home2Lon")

        @Volatile
        private var instance: Store? = null

        fun get(context: Context): Store = instance ?: synchronized(this) {
            instance ?: Store(context.applicationContext).also { instance = it }
        }
    }
}
