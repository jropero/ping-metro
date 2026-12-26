package uk.co.ekult.ping

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.provider.Settings

const val SENDER_CHANNEL = "ping"
const val ALERT_CHANNEL = "alerts"

/** False when the whole app or just this kind of notification is turned off in the phone's settings. */
fun Context.canNotify(channel: String): Boolean {
    val manager = getSystemService(NotificationManager::class.java)
    return manager.areNotificationsEnabled() &&
        // No channel yet: nobody can have turned it off.
        manager.getNotificationChannel(channel)?.importance != NotificationManager.IMPORTANCE_NONE
}

fun Context.openNotificationSettings() = startActivity(
    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName),
)
