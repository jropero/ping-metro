package uk.co.ekult.ping

import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.location.Location
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.PowerManager
import android.os.SystemClock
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
import kotlinx.coroutines.withTimeoutOrNull

private const val INTERVAL_MS = 5 * 60_000L
private const val LOCATION_TIMEOUT_MS = 30_000L
/** Play services should answer in [LOCATION_TIMEOUT_MS]; if it never does, the report goes without a new position. */
private const val LOCATION_GIVE_UP_MS = 45_000L
private const val LOCATION_MAX_AGE_MS = 60_000L
private const val LOG_EVERY_SECS = 60 * 60L
/** log.php takes 200. */
private const val LOG_PART = 200
private const val WAKE_LOCK_MS = 3 * 60_000L
private const val START_WAKE_LOCK_MS = 30_000L
private const val NOTIFICATION_ID = 1

/** Whether a 5-minute alarm must have been lost. Both in milliseconds since the phone started. */
fun isOverdue(lastAsked: Long?, now: Long) = lastAsked == null || now - lastAsked > INTERVAL_MS * 3 / 2

/**
 * An alarm asks for a report every 5 minutes (see [ReportReceiver]): a timer inside the service would
 * stop while the phone sleeps, and the alarm also brings the service back if the system killed it.
 * If an alarm is lost, [BackupJob] starts it all again.
 * Only a real start shows the notification: once swiped away, it stays away while the service lives.
 */
class PingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val reporting = Mutex()
    private lateinit var store: Store
    private lateinit var wakeLock: PowerManager.WakeLock

    private lateinit var activity: ActivityMonitor
    private lateinit var radio: RadioProbe

    /** Only used by report(), one at a time. */
    private val fixes = FixPolicy()
    private var lastSteps: Long? = null
    private var lastHealth: String? = null
    private var lastLog: Long? = null

    private fun uptime() = SystemClock.elapsedRealtime() / 1000

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        store = Store.get(this)
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ping:report")
            .apply { setReferenceCounted(false) }
        activity = ActivityMonitor(this, ::knocked).also { it.start() }
        radio = RadioProbe(this).also { it.start() }
        // Until 0.5 the alarm started the service itself. It survives the update, and that start would
        // show a notification she had swiped away.
        getSystemService(AlarmManager::class.java).cancel(
            PendingIntent.getForegroundService(this, 0, Intent(this, PingService::class.java), PendingIntent.FLAG_IMMUTABLE),
        )
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(connection)
    }

    /** Sends what waited as soon as a network really reaches the internet, not 5 minutes later. */
    private val connection = object : ConnectivityManager.NetworkCallback() {
        private var usable: Network? = null

        // Called for every change of signal or speed: only the first time per network counts.
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            if (!capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                if (usable == network) {
                    usable = null
                    Diary.note("network: no internet")
                }
            } else if (usable != network) {
                usable = network
                val wifi = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                Diary.note("network: ${if (wifi) "wifi" else "mobile or other"} works")
                if (store.state.value.enabled && store.queue.size > 0 && canNotify()) work("connection back") {
                    if (sendQueued() == SendResult.STORED) sendLog()
                }
            }
        }

        override fun onLost(network: Network) {
            Diary.note("network: lost")
            if (usable == network) usable = null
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
            Diary.note("could not run in the foreground", e)
            if (canNotify()) updateHelp(store)
            store.failed("Android no deja funcionar a la app. Revisa los permisos.")
            stopSelf()
            return START_NOT_STICKY
        }
        running = this
        return if (reportIfAllowed()) START_STICKY else START_NOT_STICKY
    }

    /** She may remove the permanent notification alone, but not all of them: Ping could not ask for help. */
    private fun reportIfAllowed(): Boolean {
        if (!canNotify()) {
            Diary.note("notifications off: not sending")
            store.failed("Las notificaciones están desactivadas: no se envía nada.")
            running = null
            stopSelf()
            return false
        }
        lastAsked = SystemClock.elapsedRealtime()
        updateHelp(store)
        work("report") { report() }
        return true
    }

    /** Told at once, to have the position of that moment; if a report is running, the next one tells it. */
    private fun knocked() {
        if (store.state.value.enabled && canNotify()) work("knock") { report() }
    }

    /** One at a time: a report already running (button and alarm together) also sends the queue. */
    private fun work(name: String, block: suspend () -> Unit) {
        if (!reporting.tryLock()) return
        wakeLock.acquire(WAKE_LOCK_MS)
        scope.launch {
            try {
                block()
            } catch (e: Exception) {
                Diary.note("$name failed", e)
                store.failed("Error interno: ${e.javaClass.simpleName}")
            } finally {
                reporting.unlock()
                wakeLock.release()
            }
        }
    }

    override fun onDestroy() {
        Diary.note("service stopped")
        running = null
        getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(connection)
        activity.stop()
        radio.stop()
        scope.cancel()
        wakeLock.release()
        super.onDestroy()
    }

    private suspend fun report() {
        // Before looking for the position: moving during the search belongs to the next report.
        val seen = activity.take()
        val look = fixes.shouldLook(seen.mayBeElsewhere(lastSteps, activity.noticesMovement), uptime())
        val newSteps = lastSteps?.let { before -> seen.steps?.minus(before) }
        lastSteps = seen.steps
        if (look) {
            val found = withTimeoutOrNull(LOCATION_GIVE_UP_MS) { currentLocation() }
            fixes.looked(
                found?.let { Fix(Point(it.latitude, it.longitude), it.takeIf(Location::hasAccuracy)?.accuracy) },
                uptime(),
            )
        }
        val fix = fixes.fix
        val battery = getSystemService(BatteryManager::class.java)
        val config = store.state.value
        store.queue.add(
            Report(
                device = config.device,
                id = UUID.randomUUID().toString(),
                at = System.currentTimeMillis() / 1000,
                lat = fix?.point?.lat,
                lon = fix?.point?.lon,
                accuracy = fix?.accuracy,
                battery = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                    .takeIf { it in 0..100 },
                charging = battery.isCharging,
                steps = seen.steps,
                plugged = isPlugged(),
                moved = seen.moved,
                unlocks = seen.use.unlocks,
                screenSecs = seen.use.seconds,
                version = packageManager.getPackageInfo(packageName, 0).longVersionCode,
                knock = seen.knock?.mg,
                knockAt = seen.knock?.at,
                motionSecs = seen.motion?.secs,
                motionAvg = seen.motion?.average,
                motionPeak = seen.motion?.peak,
                jolts = seen.motion?.jolts,
            ),
        )
        radio.sample(seen, newSteps, fixes.fix.takeIf { look })
        // Never log the position itself.
        val power = getSystemService(PowerManager::class.java)
        Diary.note("report: position=${if (fix == null) "none" else if (look) "new" else "same"} battery=${battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)} sleeping=${power.isDeviceIdleMode}")
        val health = healthText()
        if (health != lastHealth) Diary.note(health)
        lastHealth = health
        val result = sendQueued(hadPosition = fix != null)
        val due = lastLog.let { it == null || uptime() - it >= LOG_EVERY_SECS }
        if (due && result == SendResult.STORED) sendLog()
    }

    /** After a start, once an hour, and when the connection returns: what explains a silence. */
    private fun sendLog() {
        val sent = store.logSentUpTo
        val lines = Diary.since(sent)
        val config = store.state.value
        if (lines.isNotEmpty() && lines.last().at > sent) {
            for (part in lines.chunked(LOG_PART)) {
                val result = sendLog(config.token, config.device, part)
                // Refused for good: skip it, or it would block everything after it.
                if (result != SendResult.STORED && result != SendResult.REJECTED) return
                store.logSentUpTo = part.last().at
            }
        }
        lastLog = uptime()
    }

    private fun sendQueued(hadPosition: Boolean = store.state.value.lastHadPosition): SendResult? {
        val waiting = store.queue.size
        val result = store.queue.drain { body -> upload(store.state.value.token, body) }
        Diary.note("send: result=$result waiting=$waiting pending=${store.queue.size}")
        when (result) {
            SendResult.STORED -> store.sent(hadPosition)
            SendResult.REJECTED -> store.failed("El servidor ha rechazado los datos.")
            SendResult.BAD_TOKEN -> store.failed("La clave no es correcta.")
            SendResult.UNREACHABLE, null -> store.failed("Sin conexión con el servidor. Se reintentará.")
        }
        return result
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

    /** Not isCharging: that turns false on the charger once the battery is full. */
    private fun isPlugged(): Boolean? =
        registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)?.let { it != 0 }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(SENDER_CHANNEL, "Ubicación compartida", NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, SENDER_CHANNEL)
            .setSmallIcon(R.drawable.ic_pin)
            .setContentTitle("Ping está activo")
            .setContentText("Tu familia puede ver que estás bien")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    companion object {
        /** In the foreground now. */
        @Volatile
        private var running: PingService? = null

        /** When the last report was asked for in this process, in milliseconds since the phone started. */
        @Volatile
        private var lastAsked: Long? = null

        /** Kept here: a lock that is collected while held is released. */
        private var startLock: PowerManager.WakeLock? = null

        /** Sends a report now and keeps going every 5 minutes. */
        fun start(context: Context) {
            // First of all: whatever fails from here on, there is a next time.
            scheduleNext(context)
            BackupJob.schedule(context)
            val service = running
            if (service != null && service.store.state.value.enabled) {
                service.reportIfAllowed()
                return
            }
            Diary.note("starting the service")
            // The alarm keeps the phone awake only until its receiver returns, and the service starts later.
            val lock = startLock ?: context.getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ping:start")
                .apply { setReferenceCounted(false) }
                .also { startLock = it }
            lock.acquire(START_WAKE_LOCK_MS)
            context.startForegroundService(Intent(context, PingService::class.java))
        }

        /** Starts sending again if it should be on and is not, or its alarm was lost. Never fails. */
        fun resume(context: Context, from: String) {
            if (!Store.get(context).state.value.enabled) return
            if (running != null && !isOverdue(lastAsked, SystemClock.elapsedRealtime())) return
            Diary.note("not sending: resumed by $from")
            try {
                start(context)
            } catch (e: RuntimeException) {
                Diary.note("could not resume", e)
            }
        }

        fun stop(context: Context) {
            BackupJob.cancel(context)
            context.getSystemService(AlarmManager::class.java).cancel(alarm(context))
            context.stopService(Intent(context, PingService::class.java))
        }

        private fun alarm(context: Context) = PendingIntent.getBroadcast(
            context, 0, Intent(context, ReportReceiver::class.java), PendingIntent.FLAG_IMMUTABLE,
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
