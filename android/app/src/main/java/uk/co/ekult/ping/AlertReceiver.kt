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
import java.time.ZoneId
import kotlin.concurrent.thread

/** How far back to look when no sign of use is known yet. */
private const val FIRST_LOOK_SECS = 86_400L
private const val CHECK_MS = 15 * 60_000L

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
                Diary.note("alert check failed", e)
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
        val basic = item?.let { alertsOf(it, now, state.homes, before) }.orEmpty()
        // While it is silent nothing new is known about its use.
        val wanted = state.useLimits.on || state.useLimits.stoppedOut
        val quiet = if (item == null || !wanted || Alert.SILENT in basic) null else quiet(store, state, watched, now)
        val zone = ZoneId.systemDefault()
        val alerts = when {
            item != null -> basic + when {
                !wanted -> emptySet()
                quiet == null -> before intersect USE_ALERTS
                else -> useAlertsOf(quiet, item.report.at, state.useLimits, before, zone, away = Alert.AWAY in basic)
            }
            // Everything it sent is older than 7 days and gone.
            latest != null -> setOf(Alert.SILENT)
            answer == Fetched.BadToken ||
                System.currentTimeMillis() - store.lastCheckAt > CANNOT_CHECK_AFTER_MS -> before + Alert.CANNOT_CHECK
            else -> before
        }
        // Turned off, or another phone chosen, while the server was answering.
        if (store.state.value.watched != watched) return
        if (quiet?.known == true) store.lastSign = quiet.since
        // An alert nobody could see does not count as given: it comes once notifications are back on.
        val visible = context.canNotify(ALERT_CHANNEL)
        store.checked(if (visible) alerts else emptySet(), reached = latest != null)
        Diary.note("alert check: reached=${latest != null} alerts=${alerts - USE_ALERTS}" + if (visible) "" else " notifications off")

        val manager = context.getSystemService(NotificationManager::class.java)
        (before - alerts).forEach { manager.cancel(it.notificationId) }
        (alerts - before).forEach {
            val text = if (quiet != null && it in USE_ALERTS) useAlertText(it, quiet, now, zone) else alertText(it, item, now)
            manager.notify(it.notificationId, notification(context, watched, text))
        }
        // Something that happened, not a state: told once. Never in the log.
        val knock = item?.knock
        if (visible && knock != null && isNewKnock(knock, store.notifiedKnock, state.seenKnocks[watched])) {
            store.notifiedKnock = knock.at
            manager.notify(KNOCK_ID, notification(context, "$watched: golpe fuerte", knockText(knock, clock(knock.at))))
        }
    }

    /** Asks only for what came after the last known sign, to use little data. */
    private fun quiet(store: Store, state: PingState, device: String, now: Long): Quiet? {
        val last = store.lastSign
        val answer = fetchHistory(state.readToken, device, last ?: (now - FIRST_LOOK_SECS), now + 1)
        return (answer as? Fetched.Ok)?.let { quietOf(it.data, last) }
    }

    private fun notification(context: Context, title: String, text: String): Notification {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(ALERT_CHANNEL, "Avisos", NotificationManager.IMPORTANCE_HIGH),
        )
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(context, ALERT_CHANNEL)
            .setSmallIcon(R.drawable.ic_pin)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
    }

    companion object {
        private const val KNOCK_ID = 200
        private val Alert.notificationId get() = 100 + ordinal

        /** Checks now and every 15 minutes. */
        fun start(context: Context) = context.sendBroadcast(Intent(context, AlertReceiver::class.java))

        fun stop(context: Context) {
            context.getSystemService(AlarmManager::class.java).cancel(alarm(context))
            val manager = context.getSystemService(NotificationManager::class.java)
            Alert.entries.forEach { manager.cancel(it.notificationId) }
            manager.cancel(KNOCK_ID)
        }

        /** Dismissed in the app. */
        fun cancelKnock(context: Context) =
            context.getSystemService(NotificationManager::class.java).cancel(KNOCK_ID)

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
