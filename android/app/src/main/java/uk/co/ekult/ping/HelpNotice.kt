package uk.co.ekult.ping

import android.Manifest.permission.ACCESS_BACKGROUND_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import android.provider.Settings

/** What only the person holding the sender's phone can put right. */
enum class Help(val text: String) {
    PERMISSION("Ping no tiene permiso para ver la ubicación. Toca aquí para arreglarlo."),
    LOCATION_OFF("La ubicación del móvil está apagada. Toca aquí para encenderla."),
    BATTERY("El móvil puede parar Ping para ahorrar batería. Toca aquí para arreglarlo."),
}

private const val HELP_ID = 2
private const val REPEAT_MS = 24 * 60 * 60_000L

fun Context.helpNeeded(): Help? = when {
    !has(ACCESS_FINE_LOCATION) || !has(ACCESS_BACKGROUND_LOCATION) -> Help.PERMISSION
    !getSystemService(LocationManager::class.java).isLocationEnabled -> Help.LOCATION_OFF
    !readAccess().battery -> Help.BATTERY
    else -> null
}

/** Once per problem, and again after a day; taken away when it is solved. */
fun Context.updateHelp(store: Store) {
    val help = helpNeeded()
    val manager = getSystemService(NotificationManager::class.java)
    val now = System.currentTimeMillis()
    if (help == null) {
        if (store.lastHelp != null) manager.cancel(HELP_ID)
        store.lastHelp = null
        return
    }
    val last = store.lastHelp
    if (last != null && last.first == help.name && now - last.second in 0 until REPEAT_MS) return
    store.lastHelp = help.name to now
    Diary.note("asked for help: ${help.name}")
    manager.createNotificationChannel(
        NotificationChannel(ACTION_CHANNEL, "Cuando haya que hacer algo", NotificationManager.IMPORTANCE_HIGH),
    )
    val open = if (help == Help.LOCATION_OFF) {
        Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
    } else {
        Intent(this, MainActivity::class.java)
    }
    manager.notify(
        HELP_ID,
        Notification.Builder(this, ACTION_CHANNEL)
            .setSmallIcon(R.drawable.ic_pin)
            .setContentTitle("Ping necesita tu ayuda")
            .setContentText(help.text)
            .setStyle(Notification.BigTextStyle().bigText(help.text))
            .setContentIntent(PendingIntent.getActivity(this, 1, open, PendingIntent.FLAG_IMMUTABLE))
            .setAutoCancel(true)
            .build(),
    )
}
