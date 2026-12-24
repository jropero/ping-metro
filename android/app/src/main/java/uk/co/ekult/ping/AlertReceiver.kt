package uk.co.ekult.ping

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import kotlin.concurrent.thread

private const val CHECK_MS = 15 * 60_000L
private const val CHANNEL = "alerts"

/** On the viewer's phone: every 15 minutes, looks at the watched phone and notifies what is new. */
class AlertReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val store = Store.get(context)
        if (store.state.value.watched == null) return
        scheduleNext(context)
        val pending = goAsync()
        thread {
            try {
                check(context, store)
            } catch (e: RuntimeException) {
                Log.e(TAG, "alert check failed", e)
            } finally {
                pending.finish()
            }
        }
    }

    private fun check(context: Context, store: Store) {
        val state = store.state.value
        val watched = state.watched ?: return
        val before = store.activeAlerts
        val answer = fetchLatest(state.readToken)
        val latest = (answer as? Fetched.Ok)?.data
        val item = latest?.latest?.find { it.device == watched }
        val now = latest?.now ?: (System.currentTimeMillis() / 1000)
        val alerts = when {
            item != null -> alertsOf(item, now, state.home, before)
            // Everything it sent is older than 7 days and gone.
            latest != null -> setOf(Alert.SILENT)
            answer == Fetched.BadToken ||
                System.currentTimeMillis() - store.lastCheckAt > CANNOT_CHECK_AFTER_MS -> before + Alert.CANNOT_CHECK
            else -> before
        }
        // Turned off, or another phone chosen, while the server was answering.
        if (store.state.value.watched != watched) return
        store.checked(alerts, reached = latest != null)
        Log.i(TAG, "alert check: reached=${latest != null} alerts=$alerts")

        val manager = context.getSystemService(NotificationManager::class.java)
        (before - alerts).forEach { manager.cancel(it.notificationId) }
        (alerts - before).forEach { manager.notify(it.notificationId, notification(context, watched, alertText(it, item, now))) }
    }

    private fun notification(context: Context, device: String, text: String): Notification {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Avisos", NotificationManager.IMPORTANCE_HIGH),
        )
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_pin)
            .setContentTitle(device)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
    }

    companion object {
        private val Alert.notificationId get() = 100 + ordinal

        /** Checks now and every 15 minutes. */
        fun start(context: Context) = context.sendBroadcast(Intent(context, AlertReceiver::class.java))

        fun stop(context: Context) {
            context.getSystemService(AlarmManager::class.java).cancel(alarm(context))
            val manager = context.getSystemService(NotificationManager::class.java)
            Alert.entries.forEach { manager.cancel(it.notificationId) }
        }

        private fun alarm(context: Context) = PendingIntent.getBroadcast(
            context, 0, Intent(context, AlertReceiver::class.java), PendingIntent.FLAG_IMMUTABLE,
        )

        @SuppressLint("MissingPermission") // exact alarms: allowed by the battery exemption
        private fun scheduleNext(context: Context) {
            val alarms = context.getSystemService(AlarmManager::class.java)
            val at = SystemClock.elapsedRealtime() + CHECK_MS
            if (alarms.canScheduleExactAlarms()) {
                alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, alarm(context))
            } else {
                alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, alarm(context))
            }
        }
    }
}
