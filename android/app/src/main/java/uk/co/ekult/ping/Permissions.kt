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
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.net.toUri

val BASIC_PERMISSIONS = arrayOf(
    ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION, ACTIVITY_RECOGNITION, POST_NOTIFICATIONS,
)

/** Before Android 13 notifications need no permission, and asking for it always answers no. */
fun Context.has(permission: String) =
    (permission == POST_NOTIFICATIONS && Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) ||
        checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

@SuppressLint("BatteryLife") // sideloaded, and the app has to work while the phone sleeps
fun Context.askToIgnoreBatteryOptimizations() = startActivity(
    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:$packageName".toUri()),
)

data class Access(val basic: Boolean, val background: Boolean, val battery: Boolean) {
    val complete get() = basic && background && battery
}

/** The first thing still missing, or null. */
fun Context.pendingStep(): SetupStep? = when {
    !has(ACCESS_FINE_LOCATION) -> SetupStep.LOCATION
    !has(ACTIVITY_RECOGNITION) -> SetupStep.ACTIVITY
    !canNotify(SENDER_CHANNEL) -> SetupStep.NOTIFICATIONS
    !has(ACCESS_BACKGROUND_LOCATION) -> SetupStep.BACKGROUND
    !readAccess().battery -> SetupStep.BATTERY
    else -> null
}

fun Context.readAccess() = Access(
    basic = BASIC_PERMISSIONS.all { has(it) },
    background = has(ACCESS_BACKGROUND_LOCATION),
    battery = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName),
)
