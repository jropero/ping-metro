package uk.co.ekult.ping

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log

private const val AFTER_STEP_MS = 2 * 60_000L

/** Significant motion without steps is a car or a bus: not worth staying awake. */
private const val AFTER_MOTION_MS = 60_000L
private const val RENEW_MS = 60_000L
private const val SAMPLE_US = 20_000

/**
 * Reads the accelerometer only while the phone is carried, as the Samsung has to stay awake for it.
 * Everything here runs on the main thread. [onKnock] and [onEnd] too; [onEnd] tells whether there were steps.
 */
class KnockWatch(context: Context, private val onKnock: (Knock) -> Unit, private val onEnd: (walked: Boolean) -> Unit) {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val sensor = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val wakeLock = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ping:knock")
        .apply { setReferenceCounted(false) }
    private var detector = KnockDetector()
    private var on = false
    private var walked = false
    private var until = 0L
    private var renewAt = 0L

    private val listener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val now = SystemClock.elapsedRealtime()
            val mg = detector.add(now, event.values[0], event.values[1], event.values[2])
            if (mg != null) onKnock(Knock(System.currentTimeMillis() / 1000, mg))
            if (now >= until && !detector.pending) end() else if (now >= renewAt) renew(now)
        }

        override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
    }

    fun step() {
        walked = true
        watchFor(AFTER_STEP_MS)
    }

    fun motion() = watchFor(AFTER_MOTION_MS)

    fun stop() {
        if (!on) return
        on = false
        sensors.unregisterListener(listener)
        wakeLock.release()
    }

    private fun watchFor(ms: Long) {
        if (sensor == null) return
        val now = SystemClock.elapsedRealtime()
        until = maxOf(until, now + ms)
        if (on) return
        on = true
        detector = KnockDetector()
        renew(now)
        sensors.registerListener(listener, sensor, SAMPLE_US)
        // Only in logcat: when she walks does not belong in the log that is sent.
        Log.i(TAG, "accelerometer on")
    }

    // With an end, in case the sensor stops answering.
    @SuppressLint("WakelockTimeout")
    private fun renew(now: Long) {
        wakeLock.acquire(2 * RENEW_MS)
        renewAt = now + RENEW_MS
    }

    private fun end() {
        stop()
        Log.i(TAG, "accelerometer off")
        val steps = walked
        walked = false
        onEnd(steps)
    }
}
