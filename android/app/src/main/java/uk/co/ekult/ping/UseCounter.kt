package uk.co.ekult.ping

data class Use(val unlocks: Int, val seconds: Long)

/**
 * Counts unlocks and time in use between reports. In use = screen on and unlocked: a notification
 * that lights up the lock screen is not her. Times are milliseconds since boot.
 */
class UseCounter {
    private var unlocks = 0
    private var usedMs = 0L
    private var since: Long? = null

    @Synchronized
    fun unlocked(now: Long) {
        unlocks++
        if (since == null) since = now
    }

    /** The app started with the phone already in use: time counts, but that was no unlock. */
    @Synchronized
    fun alreadyInUse(now: Long) {
        if (since == null) since = now
    }

    @Synchronized
    fun screenOff(now: Long) {
        since?.let { usedMs += now - it }
        since = null
    }

    /** What happened since the last call. */
    @Synchronized
    fun take(now: Long): Use {
        since?.let {
            usedMs += now - it
            since = now
        }
        // Rounded up, so a quick look is never 0.
        return Use(unlocks, (usedMs + 999) / 1000).also {
            unlocks = 0
            usedMs = 0
        }
    }
}
