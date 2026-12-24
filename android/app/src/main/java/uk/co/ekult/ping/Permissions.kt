package uk.co.ekult.ping

import android.Manifest.permission.ACCESS_BACKGROUND_LOCATION
import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.Manifest.permission.ACTIVITY_RECOGNITION
import android.Manifest.permission.POST_NOTIFICATIONS
import android.content.Context
import android.content.pm.PackageManager
import android.os.PowerManager

val BASIC_PERMISSIONS = arrayOf(
    ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION, ACTIVITY_RECOGNITION, POST_NOTIFICATIONS,
)

fun Context.has(permission: String) =
    checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

data class Access(val basic: Boolean, val background: Boolean, val battery: Boolean) {
    val complete get() = basic && background && battery
}

fun Context.readAccess() = Access(
    basic = BASIC_PERMISSIONS.all { has(it) },
    background = has(ACCESS_BACKGROUND_LOCATION),
    battery = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName),
)
