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

    private fun read() = PingState(
        role = Role.entries.find { it.name == prefs.getString("role", null) },
        readToken = prefs.getString("readToken", null).orEmpty(),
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
