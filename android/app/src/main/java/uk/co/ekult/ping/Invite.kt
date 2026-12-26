package uk.co.ekult.ping

import java.security.SecureRandom

/** What an installation link carries (see server/invite.sh). [name] is who will see the data. */
data class Invite(val code: String, val name: String, val viewer: Boolean)

private val CODE = Regex("[0-9a-f]{32}")
private const val NAME_MAX = 40

/** Null if the link is not a whole invitation. */
fun inviteOf(code: String?, name: String?, viewer: String?): Invite? {
    if (code == null || !CODE.matches(code)) return null
    val shown = name.orEmpty().filter { it.isLetter() || it == ' ' || it == '-' }.trim().take(NAME_MAX)
    return if (shown.isEmpty()) null else Invite(code, shown, viewer == "1")
}

/** This phone's own sending key: made here, and the server only keeps its hash. */
fun newKey(): String =
    ByteArray(32).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }

sealed interface Claim {
    data class Ok(val device: String) : Claim
    /** Used by another phone, expired, or replaced by a newer link. */
    data object Refused : Claim
    data object Failed : Claim
}

/** The names claim.php and setup.php use, in the order the app asks. */
enum class SetupStep(val id: String, val missing: String) {
    LOCATION("location", "permitir la ubicación precisa"),
    ACTIVITY("activity", "permitir la actividad física"),
    NOTIFICATIONS("notifications", "permitir las notificaciones"),
    BACKGROUND("background", "ubicación: «Permitir siempre»"),
    BATTERY("battery", "permitir en segundo plano (batería)"),
}

fun missingText(step: String): String =
    SetupStep.entries.find { it.id == step }?.let { "falta ${it.missing}" } ?: "falta un paso"
