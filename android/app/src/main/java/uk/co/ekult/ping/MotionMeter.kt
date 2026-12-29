package uk.co.ekult.ping

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * How much the phone moved while the accelerometer was read, to learn what is normal and set the limits
 * of [KnockDetector]. [average] and [peak] in thousandths of g: the average is how far from resting
 * (0 is still), the peak is the hardest reading (resting is 1000). [jolts]: times it went over 3 g.
 */
data class Motion(val secs: Long, val average: Int, val peak: Int, val jolts: Int)

/** A longer silence means the sensor was off, or late: not time measured. */
private const val MAX_STEP_MS = 1_000L

/** One bump gives several readings over the limit. */
private const val JOLT_APART_MS = 1_000L

/** Adds up the readings [KnockWatch] takes anyway. Read on the main thread, taken from another. */
class MotionMeter {
    private var last: Long? = null
    private var lastJolt: Long? = null
    private var millis = 0L
    private var sum = 0.0
    private var peak = 0f
    private var jolts = 0

    /** One reading of [size] in m/s², [now] in any milliseconds. */
    @Synchronized
    fun add(now: Long, size: Float) {
        val step = last?.let { now - it } ?: 0
        last = now
        if (step in 1..MAX_STEP_MS) {
            millis += step
            sum += abs(size - GRAVITY).toDouble() * step
        }
        peak = maxOf(peak, size)
        if (size >= KNOCK_G * GRAVITY && lastJolt.let { it == null || now - it >= JOLT_APART_MS }) {
            lastJolt = now
            jolts++
        }
    }

    /** Since the last call; null, and kept for the next one, with less than a second measured. */
    @Synchronized
    fun take(): Motion? {
        if (millis < 1_000) return null
        val motion = Motion(millis / 1000, milliG(sum / millis), milliG(peak.toDouble()), jolts)
        millis = 0
        sum = 0.0
        peak = 0f
        jolts = 0
        return motion
    }

    private fun milliG(size: Double) = (size / GRAVITY * 1000).roundToInt()
}
