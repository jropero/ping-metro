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

/** On the viewer's phone: every 15 minutes, looks at the watched phones and notifies what is new. */
class AlertReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val store = Store.get(context)
        if (store.state.value.watched.isEmpty()) return
        scheduleNext(context)
        PingService.resume(context, "the alert check")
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

    private fun check(context: Context, store: Store) = synchronized(AlertReceiver) {
        val state = store.state.value
        val answer = fetchLatest(state.readToken)
        val latest = (answer as? Fetched.Ok)?.data
        // An alert nobody could see does not count as given: it comes once notifications are back on.
        val visible = context.canNotify(ALERT_CHANNEL)
        if (latest != null) store.serverAnswered()
        val cannot = latest == null && (store.cannotCheck || answer == Fetched.BadToken ||
            System.currentTimeMillis() - store.lastCheckAt > CANNOT_CHECK_AFTER_MS)
        val told = state.watched.sorted().map { device ->
            val alerts = if (latest == null) store.activeAlerts(device) else checkOne(context, store, state, device, latest, visible)
            "$device${alerts - USE_ALERTS}"
        }
        Diary.note("alert check: reached=${latest != null} alerts=$told" + if (visible) "" else " notifications off")

        val manager = context.getSystemService(NotificationManager::class.java)
        if (cannot && visible && !store.cannotCheck) {
            manager.notify(CANNOT_ID, notification(context, "Ping", alertText(Alert.CANNOT_CHECK, null, 0)))
        } else if (!cannot) {
            manager.cancel(CANNOT_ID)
        }
        store.cannotCheck = cannot && visible
    }

    /** Notifies what is new about one phone and gives what is wrong with it. */
    private fun checkOne(
        context: Context, store: Store, state: PingState, device: String, latest: Latest, visible: Boolean,
    ): Set<Alert> {
        val before = store.activeAlerts(device)
        val limits = state.useLimits[device] ?: UseLimits()
        val item = latest.latest.find { it.device == device }
        val now = latest.now
        val zone = ZoneId.systemDefault()
        val basic = item?.let { alertsOf(it, now, state.homes[device].orEmpty(), before, state.silentMinutes(device)) }.orEmpty()
        // While it is silent nothing new is known about its use.
        val wanted = limits.on || limits.stoppedOut
        val quiet = if (item == null || !wanted || Alert.SILENT in basic) null else quiet(store, state, device, now)
        val alerts = when {
            // Everything it sent is older than 7 days and gone.
            item == null -> setOf(Alert.SILENT)
            !wanted -> basic
            quiet == null -> basic + (before intersect USE_ALERTS)
            else -> basic + useAlertsOf(quiet, item.report.at, limits, before, zone, away = Alert.AWAY in basic)
        }
        // Turned off while the server was answering.
        if (device !in store.state.value.watched) return emptySet()
        if (quiet?.known == true) store.setLastSign(device, quiet.since)
        store.setActiveAlerts(device, if (visible) alerts else emptySet())

        // The tag keeps the phones' notifications apart.
        val manager = context.getSystemService(NotificationManager::class.java)
        (before - alerts).forEach { manager.cancel(device, it.notificationId) }
        // Still an active alert: the main page shows it, and "stopped while out" needs it.
        val muted = if (device in state.awayMuted) setOf(Alert.AWAY) else emptySet()
        muted.forEach { manager.cancel(device, it.notificationId) }
        if (!visible) return alerts
        (alerts - before - muted).forEach {
            val text = if (quiet != null && it in USE_ALERTS) useAlertText(it, quiet, now, zone) else alertText(it, item, now)
            manager.notify(device, it.notificationId, notification(context, device, text))
        }
        // Something that happened, not a state: told once. Never in the log.
        val knock = item?.knockToTell(state.knockCeiling(device))
        if (knock != null && isNewKnock(knock, store.notifiedKnock(device), state.seenKnocks[device])) {
            store.setNotifiedKnock(device, knock.at)
            manager.notify(device, KNOCK_ID, notification(context, "$device: golpe fuerte", knockText(knock, clock(knock.at))))
        }
        return alerts
    }

    /** Asks only for what came after the last known sign, to use little data. */
    private fun quiet(store: Store, state: PingState, device: String, now: Long): Quiet? {
        val last = store.lastSign(device)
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
        private const val CANNOT_ID = 201
        private val Alert.notificationId get() = 100 + ordinal

        /** Checks now and every 15 minutes. */
        fun start(context: Context) = context.sendBroadcast(Intent(context, AlertReceiver::class.java))

        /** No more alerts about [device]; the checks go on if [others] are watched. */
        fun stop(context: Context, device: String, others: Boolean) {
            val manager = context.getSystemService(NotificationManager::class.java)
            Alert.entries.forEach { manager.cancel(device, it.notificationId) }
            manager.cancel(device, KNOCK_ID)
            if (others) return
            manager.cancel(CANNOT_ID)
            context.getSystemService(AlarmManager::class.java).cancel(alarm(context))
        }

        /** Dismissed in the app. */
        fun cancelKnock(context: Context, device: String) =
            context.getSystemService(NotificationManager::class.java).cancel(device, KNOCK_ID)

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
