package uk.co.ekult.ping

/** A position worth sending again while the phone lies still. */
data class Fix(val point: Point, val accuracy: Float?)

private const val REFRESH_SECS = 60 * 60L
private const val RETRY_SECS = 15 * 60L
private const val GOOD_ACCURACY_M = 50f

/**
 * Decides when to look for the position: always while the phone is going somewhere, once more after it stops,
 * then only once an hour in case the sensors missed something. Times are seconds since boot.
 */
class FixPolicy {
    private var still = 0
    private var lastTry: Long? = null

    /** The last position found; null if the last try found none. */
    var fix: Fix? = null
        private set

    /** Call once per report. [travelled] is about the time since the previous one. */
    fun shouldLook(travelled: Boolean, now: Long): Boolean {
        still = if (travelled) 0 else still + 1
        val last = lastTry
        if (last == null || still < 2) return true
        val accuracy = fix?.accuracy
        val good = accuracy != null && accuracy <= GOOD_ACCURACY_M
        return now - last >= if (good) REFRESH_SECS else RETRY_SECS
    }

    fun looked(found: Fix?, now: Long) {
        fix = found
        lastTry = now
    }
}
