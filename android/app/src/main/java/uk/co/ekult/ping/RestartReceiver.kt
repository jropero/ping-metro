package uk.co.ekult.ping

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/** Alarms are lost on a reboot, and an app update stops the service. */
class RestartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) return
        val state = Store.get(context).state.value
        if (state.watched != null) AlertReceiver.start(context)
        if (!state.enabled) return
        try {
            PingService.start(context)
        } catch (e: IllegalStateException) {
            Log.e(TAG, "could not restart after ${intent.action}", e)
        }
    }
}
