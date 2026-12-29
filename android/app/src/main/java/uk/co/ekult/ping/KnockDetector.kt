package uk.co.ekult.ping

import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.serialization.Serializable

/** A hard knock after which the phone lay still. [mg]: thousandths of g at the peak; resting is 1000. */
@Serializable
data class Knock(val at: Long, val mg: Int)

fun strengthText(mg: Int): String = "%.1f g".format(Locale.forLanguageTag("es-ES"), mg / 1000.0)

/** For averages, which are often under 0.1 g. */
fun preciseText(mg: Int): String = "%.2f g".format(Locale.forLanguageTag("es-ES"), mg / 1000.0)

const val GRAVITY = 9.80665f
const val KNOCK_G = 3f

/** Bouncing and rolling right after the knock says nothing yet. */
private const val SETTLE_MS = 2_000L
private const val BLOCK_MS = 1_000L

/** Seconds in a row without moving. */
private const val STILL_BLOCKS = 20
private const val GIVE_UP_MS = 90_000L

/** Most difference within one second, in m/s²: breathing is less, a hand holding the phone is more. */
private const val STILL_RANGE = 1f

/**
 * On trial: a knock over 3 g and then 20 s of stillness within a minute and a half. It may be a fall,
 * but also a dropped phone or one put down hard; a soft fall is missed.
 */
class KnockDetector {
    private var knockAt = 0L
    private var peak = 0f
    private var blockStart = 0L
    private var low = 0f
    private var high = 0f
    private var still = 0

    /** Heard a knock and waiting to know whether it stays still. */
    var pending = false
        private set

    /** One reading of [size] in m/s², in any direction, [now] in any milliseconds. Gives the peak in thousandths of g once confirmed. */
    fun add(now: Long, size: Float): Int? {
        if (size >= KNOCK_G * GRAVITY) {
            peak = if (pending) maxOf(peak, size) else size
            pending = true
            knockAt = now
            still = 0
            startBlock(now + SETTLE_MS, size)
            return null
        }
        if (!pending || now < blockStart) return null
        if (now - knockAt > GIVE_UP_MS) {
            pending = false
            return null
        }
        if (now - blockStart >= BLOCK_MS) {
            // The first block starts with the knock itself in it, see startBlock.
            still = if (high - low <= STILL_RANGE) still + 1 else 0
            startBlock(now, size)
            if (still >= STILL_BLOCKS) {
                pending = false
                return (peak / GRAVITY * 1000).roundToInt()
            }
        }
        low = minOf(low, size)
        high = maxOf(high, size)
        return null
    }

    private fun startBlock(at: Long, size: Float) {
        blockStart = at
        low = size
        high = size
    }
}
