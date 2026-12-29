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
    /** The phones this one gets alerts about. */
    val watched: Set<String>,
    /** Where each phone lives. */
    val homes: Map<String, List<Point>>,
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
    /** By phone; the usual ones if missing. */
    val useLimits: Map<String, UseLimits>,
    /** The last knock dismissed from the main page, by phone. */
    val seenKnocks: Map<String, Long>,
    /** From how many g a knock is always told, by phone; [USUAL_CEILING] if missing. */
    val knockCeilings: Map<String, Int>,
    /** By phone; [USUAL_SILENT_MINUTES] if missing. */
    val silentLimits: Map<String, Int>,
    /** Phones whose leaving home is shown but not notified. */
    val awayMuted: Set<String>,
) {
    fun silentMinutes(device: String) = silentLimits[device] ?: USUAL_SILENT_MINUTES
    fun knockCeiling(device: String) = knockCeilings[device] ?: USUAL_CEILING
}

/** Settings and last results, kept in SharedPreferences and shared by the service and the screen. */
class Store private constructor(context: Context) {
    private val prefs = context.getSharedPreferences("ping", Context.MODE_PRIVATE)
    val queue = ReportQueue(File(context.filesDir, "queue"))

    init {
        moveOldSettings()
    }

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

    /** Starts from nothing: what was wrong before the alerts were off says nothing about now. */
    fun watch(device: String, on: Boolean) = update {
        val before = state.value.watched
        putStringSet("watching", if (on) before + device else before - device)
        listOf(ALERTS, LAST_SIGN, NOTIFIED_KNOCK).forEach { remove("$it$device") }
        if (before.isEmpty()) {
            putLong("lastCheckAt", System.currentTimeMillis())
            remove("cannotCheck")
        }
    }

    /** Each phone has its own, whether or not there are alerts about it. */
    fun setHomes(device: String, homes: List<Point>) = update { putString("$HOMES$device", homesText(homes)) }

    fun activeAlerts(device: String): Set<Alert> =
        prefs.getStringSet("$ALERTS$device", null).orEmpty()
            .mapNotNull { name -> Alert.entries.find { it.name == name } }.toSet()

    fun setActiveAlerts(device: String, alerts: Set<Alert>) =
        update { putStringSet("$ALERTS$device", alerts.map { it.name }.toSet()) }

    /** Last time a phone was touched, Unix seconds. Nothing older than 7 days is kept. */
    fun lastSign(device: String): Long? =
        prefs.getLong("$LAST_SIGN$device", 0).takeIf { it > System.currentTimeMillis() / 1000 - KEEP_SECS }

    fun setLastSign(device: String, at: Long) = prefs.edit { putLong("$LAST_SIGN$device", at) }

    /** Time of the last knock of a phone that was notified. */
    fun notifiedKnock(device: String): Long = prefs.getLong("$NOTIFIED_KNOCK$device", 0)

    fun setNotifiedKnock(device: String, at: Long) = prefs.edit { putLong("$NOTIFIED_KNOCK$device", at) }

    fun knockSeen(device: String, knock: Knock) = update { putLong("$SEEN_KNOCK$device", knock.at) }

    fun setAwayAlert(device: String, on: Boolean) = update { putBoolean("$AWAY_MUTED$device", !on) }

    fun setSilentMinutes(device: String, minutes: Int) = update { putInt("$SILENT$device", minutes) }

    fun setKnockCeiling(device: String, ceiling: Int) = update { putInt("$CEILING$device", ceiling) }

    fun setUseLimits(device: String, limits: UseLimits) = update { putString("$LIMITS$device", limitsText(limits)) }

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

    /** Told that the server does not answer. */
    var cannotCheck: Boolean
        get() = prefs.getBoolean("cannotCheck", false)
        set(now) = prefs.edit { putBoolean("cannotCheck", now) }

    fun serverAnswered() = prefs.edit { putLong("lastCheckAt", System.currentTimeMillis()) }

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

    /** Until 0.9 only one phone could be watched, and homes and limits were its own. */
    private fun moveOldSettings() {
        val device = prefs.getString("watched", null)
        val oldHomes = listOf("homeLat" to "homeLon", "home2Lat" to "home2Lon")
        val old = oldHomes.flatMap { it.toList() } +
            listOf("watched", "alerts", "lastSign", "notifiedKnock", "useAlerts", "useMorning", "useIdleHours", "stoppedOut")
        if (old.none(prefs::contains)) return
        prefs.edit {
            if (device != null) {
                putStringSet("watching", setOf(device))
                val homes = oldHomes.mapNotNull { (lat, lon) ->
                    homesOf("${prefs.getString(lat, null)},${prefs.getString(lon, null)}").firstOrNull()
                }
                if (homes.isNotEmpty()) putString("$HOMES$device", homesText(homes))
                prefs.getStringSet("alerts", null)?.let { putStringSet("$ALERTS$device", it.toSet()) }
                if (prefs.contains("lastSign")) putLong("$LAST_SIGN$device", prefs.getLong("lastSign", 0))
                if (prefs.contains("notifiedKnock")) putLong("$NOTIFIED_KNOCK$device", prefs.getLong("notifiedKnock", 0))
                val usual = UseLimits()
                val limits = UseLimits(
                    prefs.getBoolean("useAlerts", usual.on),
                    prefs.getInt("useMorning", usual.morning),
                    prefs.getInt("useIdleHours", usual.idleHours),
                    prefs.getBoolean("stoppedOut", usual.stoppedOut),
                )
                if (limits != usual) putString("$LIMITS$device", limitsText(limits))
            }
            old.forEach { remove(it) }
        }
    }

    /** Every setting whose name starts with [prefix], by what follows it: the phone. */
    private fun <T : Any> byDevice(prefix: String, read: (Any?) -> T?): Map<String, T> =
        prefs.all.filterKeys { it.startsWith(prefix) }
            .mapNotNull { (key, value) -> read(value)?.let { key.removePrefix(prefix) to it } }.toMap()

    private fun read() = PingState(
        role = Role.entries.find { it.name == prefs.getString("role", null) },
        readToken = prefs.getString("readToken", null).orEmpty(),
        watched = prefs.getStringSet("watching", null).orEmpty().toSet(),
        homes = byDevice(HOMES) { homesOf(it as? String) },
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
        seenKnocks = byDevice(SEEN_KNOCK) { it as? Long },
        knockCeilings = byDevice(CEILING) { it as? Int },
        silentLimits = byDevice(SILENT) { it as? Int },
        awayMuted = byDevice(AWAY_MUTED) { it as? Boolean }.filterValues { it }.keys,
        useLimits = byDevice(LIMITS) { limitsOf(it as? String) },
    )

    companion object {
        private const val SEEN_KNOCK = "seenKnock-"

        private const val AWAY_MUTED = "awayMuted-"
        private const val SILENT = "silentMinutes-"
        private const val CEILING = "knockCeiling-"
        private const val HOMES = "homes-"
        private const val LIMITS = "limits-"
        private const val ALERTS = "alerts-"
        private const val LAST_SIGN = "lastSign-"
        private const val NOTIFIED_KNOCK = "notifiedKnock-"

        @Volatile
        private var instance: Store? = null

        fun get(context: Context): Store = instance ?: synchronized(this) {
            instance ?: Store(context.applicationContext).also { instance = it }
        }
    }
}
