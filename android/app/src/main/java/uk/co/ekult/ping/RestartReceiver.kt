package uk.co.ekult.ping

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Alarms are lost on a reboot, and an app update stops the service. Turning notifications off or on
 * stops or resumes sending at once: the service checks them on every start.
 */
class RestartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_MY_PACKAGE_REPLACED &&
            intent.action != NotificationManager.ACTION_APP_BLOCK_STATE_CHANGED &&
            intent.action != NotificationManager.ACTION_NOTIFICATION_CHANNEL_BLOCK_STATE_CHANGED
        ) return
        val state = Store.get(context).state.value
        if (state.watched.isNotEmpty()) AlertReceiver.start(context)
        if (!state.enabled) return
        try {
            PingService.start(context)
        } catch (e: IllegalStateException) {
            Diary.note("could not restart after ${intent.action}", e)
        }
    }
}
