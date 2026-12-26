package uk.co.ekult.ping

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.provider.Settings

const val SENDER_CHANNEL = "ping"
const val ALERT_CHANNEL = "alerts"

/** On the sender: only when she has to do something. */
const val ACTION_CHANNEL = "action"

/** Whether the app may show anything. Without it the sender stops: it could not even ask for help. */
fun Context.canNotify(): Boolean = getSystemService(NotificationManager::class.java).areNotificationsEnabled()

/** False when the whole app or just this kind of notification is turned off in the phone's settings. */
fun Context.canNotify(channel: String): Boolean {
    val manager = getSystemService(NotificationManager::class.java)
    return manager.areNotificationsEnabled() &&
        // No channel yet: nobody can have turned it off.
        manager.getNotificationChannel(channel)?.importance != NotificationManager.IMPORTANCE_NONE
}

/** The one switch that removes a kind of notification for good; only the user can move it. */
fun Context.openChannelSettings(channel: String) = startActivity(
    Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        .putExtra(Settings.EXTRA_CHANNEL_ID, channel),
)

fun Context.openNotificationSettings() = startActivity(
    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName),
)
