package uk.co.ekult.ping

import android.Manifest.permission.ACCESS_BACKGROUND_LOCATION
import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.Manifest.permission.ACTIVITY_RECOGNITION
import android.Manifest.permission.POST_NOTIFICATIONS
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.PowerManager
import android.provider.Settings
import androidx.core.net.toUri

val BASIC_PERMISSIONS = arrayOf(
    ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION, ACTIVITY_RECOGNITION, POST_NOTIFICATIONS,
)

fun Context.has(permission: String) =
    checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

@SuppressLint("BatteryLife") // sideloaded, and the app has to work while the phone sleeps
fun Context.askToIgnoreBatteryOptimizations() = startActivity(
    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:$packageName".toUri()),
)

data class Access(val basic: Boolean, val background: Boolean, val battery: Boolean) {
    val complete get() = basic && background && battery
}

fun Context.readAccess() = Access(
    basic = BASIC_PERMISSIONS.all { has(it) },
    background = has(ACCESS_BACKGROUND_LOCATION),
    battery = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName),
)
