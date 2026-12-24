package uk.co.ekult.ping

import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.Manifest.permission.ACTIVITY_RECOGNITION
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.os.BatteryManager
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import java.util.UUID
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex

private const val INTERVAL_MS = 5 * 60_000L
private const val LOCATION_TIMEOUT_MS = 30_000L
private const val LOCATION_MAX_AGE_MS = 60_000L
private const val WAKE_LOCK_MS = 3 * 60_000L
private const val CHANNEL = "ping"
private const val NOTIFICATION_ID = 1

/**
 * Every start is one report. An alarm starts the service again every 5 minutes: a timer inside the
 * service would stop while the phone sleeps, and the alarm also brings the service back if the
 * system killed it.
 */
class PingService : Service(), SensorEventListener {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val reporting = Mutex()
    private lateinit var store: Store
    private lateinit var wakeLock: PowerManager.WakeLock

    @Volatile
    private var steps: Long? = null

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        store = Store.get(this)
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ping:report")
            .apply { setReferenceCounted(false) }
        // Stays registered: the counter may stop counting when nobody listens.
        if (has(ACTIVITY_RECOGNITION)) {
            val sensors = getSystemService(SensorManager::class.java)
            sensors.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)?.let {
                sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!store.state.value.enabled) {
            stopSelf()
            return START_NOT_STICKY
        }
        scheduleNext(this)
        try {
            startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } catch (e: RuntimeException) {
            // Location permission revoked, or a background start the system refused.
            Log.e(TAG, "could not run in the foreground", e)
            store.failed("Android no deja funcionar a la app. Revisa los permisos.")
            stopSelf()
            return START_NOT_STICKY
        }
        // A start during a report (button and alarm together) adds nothing.
        if (reporting.tryLock()) {
            wakeLock.acquire(WAKE_LOCK_MS)
            scope.launch {
                try {
                    report()
                } catch (e: Exception) {
                    Log.e(TAG, "report failed", e)
                    store.failed("Error interno: ${e.javaClass.simpleName}")
                } finally {
                    reporting.unlock()
                    wakeLock.release()
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        getSystemService(SensorManager::class.java).unregisterListener(this)
        scope.cancel()
        wakeLock.release()
        super.onDestroy()
    }

    private suspend fun report() {
        val location = currentLocation()
        val battery = getSystemService(BatteryManager::class.java)
        val config = store.state.value
        store.queue.add(
            Report(
                device = config.device,
                id = UUID.randomUUID().toString(),
                at = System.currentTimeMillis() / 1000,
                lat = location?.latitude,
                lon = location?.longitude,
                accuracy = location?.takeIf { it.hasAccuracy() }?.accuracy,
                battery = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                    .takeIf { it in 0..100 },
                charging = battery.isCharging,
                steps = steps,
            ),
        )
        val result = store.queue.drain { body -> upload(config.token, body) }
        // Never log the position itself.
        Log.i(TAG, "report: position=${location != null} result=$result pending=${store.queue.size}")
        when (result) {
            SendResult.STORED -> store.sent(hadPosition = location != null)
            SendResult.REJECTED -> store.failed("El servidor ha rechazado los datos.")
            SendResult.BAD_TOKEN -> store.failed("La clave no es correcta.")
            SendResult.UNREACHABLE, null -> store.failed("Sin conexión con el servidor. Se reintentará.")
        }
    }

    @SuppressLint("MissingPermission") // checked in the first line
    private suspend fun currentLocation(): Location? {
        if (!has(ACCESS_FINE_LOCATION)) return null
        val request = CurrentLocationRequest.Builder()
            .setPriority(Priority.PRIORITY_HIGH_ACCURACY)
            .setDurationMillis(LOCATION_TIMEOUT_MS)
            .setMaxUpdateAgeMillis(LOCATION_MAX_AGE_MS)
            .build()
        return suspendCancellableCoroutine { continuation ->
            val cancellation = CancellationTokenSource()
            continuation.invokeOnCancellation { cancellation.cancel() }
            LocationServices.getFusedLocationProviderClient(this)
                .getCurrentLocation(request, cancellation.token)
                .addOnCompleteListener { task ->
                    if (continuation.isActive) {
                        continuation.resume(if (task.isSuccessful) task.result else null)
                    }
                }
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        steps = event.values[0].toLong()
    }

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Ubicación compartida", NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_pin)
            .setContentTitle("Compartiendo tu ubicación")
            .setContentText("Se envía cada 5 minutos")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    companion object {
        /** Sends a report now and keeps going every 5 minutes. */
        fun start(context: Context) {
            context.startForegroundService(Intent(context, PingService::class.java))
        }

        fun stop(context: Context) {
            context.getSystemService(AlarmManager::class.java).cancel(alarm(context))
            context.stopService(Intent(context, PingService::class.java))
        }

        private fun alarm(context: Context) = PendingIntent.getForegroundService(
            context, 0, Intent(context, PingService::class.java), PendingIntent.FLAG_IMMUTABLE,
        )

        @SuppressLint("MissingPermission") // exact alarms: allowed by the battery exemption
        private fun scheduleNext(context: Context) {
            val alarms = context.getSystemService(AlarmManager::class.java)
            val at = SystemClock.elapsedRealtime() + INTERVAL_MS
            if (alarms.canScheduleExactAlarms()) {
                alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, alarm(context))
            } else {
                alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, alarm(context))
            }
        }
    }
}
