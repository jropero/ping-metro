package uk.co.ekult.ping

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** The alarm every 5 minutes: one report, starting the service only if it is not running. */
class ReportReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!Store.get(context).state.value.enabled) return
        try {
            PingService.start(context)
        } catch (e: IllegalStateException) {
            Diary.note("could not start from the alarm", e)
        }
    }
}
