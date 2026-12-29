package uk.co.ekult.ping

import android.Manifest.permission.ACTIVITY_RECOGNITION
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.TriggerEvent
import android.hardware.TriggerEventListener
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat

/** [moved]: somebody at least touched the phone. [travelled]: it may be going somewhere, which a tilt does not tell. */
data class Seen(
    val steps: Long?,
    val moved: Boolean,
    val travelled: Boolean,
    val use: Use,
    val knock: Knock? = null,
    val motion: Motion? = null,
) {
    /** Whether the last position may be wrong now. Without the motion sensor, "not travelled" means nothing. */
    fun mayBeElsewhere(lastSteps: Long?, noticesMovement: Boolean) =
        travelled || steps != lastSteps || !noticesMovement
}

/** Watches for signs of life between reports, only with sensors that let the phone sleep. */
class ActivityMonitor(private val context: Context, onKnock: () -> Unit) {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val use = UseCounter()

    @Volatile
    private var steps: Long? = null

    @Volatile
    private var moved = false

    @Volatile
    private var travelled = false

    /** The hardest since the last report. */
    @Volatile
    private var knock: Knock? = null

    private val knocks = KnockWatch(
        context,
        onKnock = {
            if (it.mg >= (knock?.mg ?: 0)) knock = it
            onKnock()
        },
        // Walking again must wake the phone, without waiting for the next report.
        onEnd = { walked -> if (walked) armMotion() },
    )

    /** Walking or driving away sets off this sensor; tilt alone could miss a smooth ride. */
    val noticesMovement = sensors.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION) != null

    private val stepListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val now = event.values[0].toLong()
            // The first value is only the count so far.
            if (steps != null && steps != now) knocks.step()
            steps = now
        }

        override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
    }

    // Both wake the phone, so each is heard once per report and armed again by take().
    private val tiltListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            sensors.unregisterListener(this)
            movedBy("tilt")
        }

        override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
    }
    private val motionListener = object : TriggerEventListener() {
        override fun onTrigger(event: TriggerEvent) {
            travelled = true
            knocks.motion()
            movedBy("significant motion")
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_USER_PRESENT -> use.unlocked(SystemClock.elapsedRealtime())
                Intent.ACTION_SCREEN_OFF -> use.screenOff(SystemClock.elapsedRealtime())
            }
        }
    }

    fun start() {
        val screen = IntentFilter(Intent.ACTION_USER_PRESENT).apply { addAction(Intent.ACTION_SCREEN_OFF) }
        // Exported: the unlock comes from SystemUI, which is not the system user, and a receiver that is
        // not exported never hears it. Only the system may send either action, so no app can fake one.
        ContextCompat.registerReceiver(context, screenReceiver, screen, ContextCompat.RECEIVER_EXPORTED)
        if (context.getSystemService(PowerManager::class.java).isInteractive &&
            !context.getSystemService(KeyguardManager::class.java).isKeyguardLocked
        ) {
            use.alreadyInUse(SystemClock.elapsedRealtime())
        }
        // Stays registered: the counter may stop counting when nobody listens.
        if (context.has(ACTIVITY_RECOGNITION)) listen(stepListener, Sensor.TYPE_STEP_COUNTER)
        armMovement()
    }

    fun stop() {
        context.unregisterReceiver(screenReceiver)
        knocks.stop()
        sensors.unregisterListener(stepListener)
        disarmMovement()
    }

    /** What was seen since the last call. */
    fun take(): Seen {
        val seen = Seen(steps, moved, travelled, use.take(SystemClock.elapsedRealtime()), knock, knocks.takeMotion())
        knock = null
        moved = false
        travelled = false
        disarmMovement()
        armMovement()
        return seen
    }

    private fun movedBy(sensor: String) {
        Log.i(TAG, "moved: $sensor")
        moved = true
    }

    private fun armMovement() {
        listen(tiltListener, TYPE_TILT_DETECTOR)
        armMotion()
    }

    private fun armMotion() {
        sensors.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION)?.let {
            sensors.requestTriggerSensor(motionListener, it)
        }
    }

    private fun disarmMovement() {
        sensors.unregisterListener(tiltListener)
        sensors.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION)?.let {
            sensors.cancelTriggerSensor(motionListener, it)
        }
    }

    private fun listen(listener: SensorEventListener, type: Int) {
        // Either variant: some phones only have the wake-up one, which getDefaultSensor may not give.
        val sensor = sensors.getDefaultSensor(type) ?: sensors.getSensorList(type).firstOrNull()
        if (sensor == null) {
            Log.w(TAG, "no sensor of type $type")
        } else {
            sensors.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL)
        }
    }

    private companion object {
        /** Sensor.TYPE_TILT_DETECTOR, hidden from the SDK; both phones have it, without a permission. */
        const val TYPE_TILT_DETECTOR = 22
    }
}
