package uk.co.ekult.ping

import android.Manifest.permission.ACCESS_BACKGROUND_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.Manifest.permission.ACTIVITY_RECOGNITION
import android.app.ActivityManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import android.location.LocationManager
import android.os.Build
import android.os.PowerManager
import kotlin.math.roundToInt

/** What the phone allows Ping to do, for the log: the usual reasons why a phone goes silent. */
fun Context.healthText(): String {
    val power = getSystemService(PowerManager::class.java)
    return listOf(
        "app" to packageManager.getPackageInfo(packageName, 0).longVersionCode,
        "phone" to Build.MODEL,
        "android" to Build.VERSION.RELEASE,
        "patch" to Build.VERSION.SECURITY_PATCH,
        "location on" to getSystemService(LocationManager::class.java).isLocationEnabled,
        "precise" to has(ACCESS_FINE_LOCATION),
        "always" to has(ACCESS_BACKGROUND_LOCATION),
        "activity" to has(ACTIVITY_RECOGNITION),
        "notifications" to canNotify(),
        "permanent notice" to canNotify(SENDER_CHANNEL),
        "battery exempt" to power.isIgnoringBatteryOptimizations(packageName),
        "power saving" to power.isPowerSaveMode,
        "restricted" to getSystemService(ActivityManager::class.java).isBackgroundRestricted,
        // In g: knocks over 3 g need a sensor that reaches that far.
        "accelerometer" to getSystemService(SensorManager::class.java).getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            ?.let { (it.maximumRange / GRAVITY).roundToInt() },
        "standby" to getSystemService(UsageStatsManager::class.java).appStandbyBucket,
    ).joinToString(" ", "state: ") { (name, value) -> "${name.replace(' ', '_')}=${value.toString().replace(' ', '_')}" }
}
