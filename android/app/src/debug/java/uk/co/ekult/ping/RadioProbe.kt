package uk.co.ekult.ping

import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.Manifest.permission.BLUETOOTH_CONNECT
import android.Manifest.permission.BLUETOOTH_SCAN
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.Location
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import java.io.File
import java.nio.ByteBuffer
import java.time.LocalTime
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

private const val WIFI_WAIT_MS = 12_000L
private const val BLE_SCAN_MS = 10_000L
private const val FRESH_MS = 30_000L
private const val LOCK_MS = 60_000L
private const val MAX_ADVERTS = 1000
const val NIGHT_ENDS = 7

/** From 0:00 to 7:00, one hour with scans and one without, to compare what the battery loses. */
fun scansAt(hour: Int) = hour >= NIGHT_ENDS || hour % 2 == 0

/** One file per hour, named by its hour since 1970: old ones go before anything in them is 7 days old. */
fun isExpired(name: String, now: Long) =
    name.substringBefore('.').toLongOrNull().let { it == null || it * 3600 <= now - KEEP_SECS }

/** Kinds of data in an advert: one of these is in nearly all of them. */
private val AD_TYPES = listOf(0x01, 0x02, 0x03, 0x06, 0x07, 0x09, 0x16, 0xFF)

/**
 * A trial, only on the moto g55 and only in debug builds: with each report, which Wi-Fi access points and
 * Bluetooth devices are around, and what the battery says, to see whether it would tell anything useful.
 * All of it as received, names and addresses included (decided by the user), so it stays in the folder
 * radio/ on the phone, for 7 days: never in [Diary], logcat or the server.
 * Read the totals with `python3 android/radio.py`.
 */
class RadioProbe(private val context: Context) {
    private val on = Build.MODEL.startsWith("moto g55")
    private val folder = File(context.filesDir, "radio")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val busy = AtomicBoolean()
    private var lastFix: Fix? = null
    private val lock = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ping:radio")
        .apply { setReferenceCounted(false) }

    /** Devices that connect to this phone: a car, headphones, a watch. */
    private val links = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission") // registered only with it
        override fun onReceive(context: Context, intent: Intent) {
            val device = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                ?: return
            runCatching {
                write(
                    JSONObject().put("link", if (intent.action == BluetoothDevice.ACTION_ACL_CONNECTED) "on" else "off")
                        .put("address", device.address).put("name", device.name).put("bond", device.bondState)
                        .put("class", device.bluetoothClass?.deviceClass).put("type", device.type),
                )
            }
        }
    }
    private var listening = false

    fun start() {
        if (!on) {
            folder.deleteRecursively()
            return
        }
        clean()
        if (!context.has(BLUETOOTH_CONNECT)) return
        val filter = IntentFilter(BluetoothDevice.ACTION_ACL_CONNECTED)
            .apply { addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED) }
        // Exported: the Bluetooth app sends them. Only the system may.
        ContextCompat.registerReceiver(context, links, filter, ContextCompat.RECEIVER_EXPORTED)
        listening = true
    }

    fun stop() {
        if (listening) context.unregisterReceiver(links)
        listening = false
        scope.cancel()
        lock.release()
    }

    /** Returns at once: the report does not wait for it. [fix] only gives the metres since the last one. */
    fun sample(seen: Seen, newSteps: Long?, fix: Fix?) {
        if (!on || !busy.compareAndSet(false, true)) return
        val metres = fix?.let { now -> lastFix?.let { metres(it, now) } }
        if (fix != null) lastFix = fix
        lock.acquire(LOCK_MS)
        scope.launch {
            try {
                val line = JSONObject().put("travelled", seen.travelled).put("moved", seen.moved)
                    .put("steps", newSteps).put("metres", metres).put("accuracy", fix?.accuracy?.toInt())
                    .put("battery", battery())
                if (scansAt(LocalTime.now().hour)) {
                    val wifi = async { runCatching { wifi() }.getOrElse(::failure) }
                    val ble = async { runCatching { bluetooth() }.getOrElse(::failure) }
                    line.put("wifi", wifi.await()).put("ble", ble.await()).put("after", battery())
                }
                write(line)
            } catch (e: Exception) {
                Log.w(TAG, "radio: ${e.javaClass.simpleName}")
            } finally {
                busy.set(false)
                lock.release()
            }
        }
    }

    private fun failure(e: Throwable) = JSONObject().put("error", e.javaClass.simpleName)

    @Suppress("DEPRECATION") // startScan and connectionInfo still work, also behind the VPN
    @SuppressLint("MissingPermission")
    private suspend fun wifi(): JSONObject {
        if (!context.has(ACCESS_FINE_LOCATION)) return JSONObject().put("error", "permission")
        val wifi = context.getSystemService(WifiManager::class.java)
        val done = CompletableDeferred<Boolean>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                done.complete(intent.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false))
            }
        }
        ContextCompat.registerReceiver(
            context, receiver, IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION), ContextCompat.RECEIVER_EXPORTED,
        )
        val asked: Boolean
        val updated: Boolean?
        try {
            asked = wifi.startScan()
            updated = if (asked) withTimeoutOrNull(WIFI_WAIT_MS) { done.await() } else null
        } finally {
            context.unregisterReceiver(receiver)
        }
        val now = SystemClock.elapsedRealtime()
        val around = JSONArray()
        wifi.scanResults.filter { now - it.timestamp / 1000 < FRESH_MS }.sortedByDescending { it.level }.forEach {
            around.put(
                JSONObject().put("ssid", it.SSID).put("bssid", it.BSSID).put("level", it.level)
                    .put("frequency", it.frequency).put("width", it.channelWidth)
                    .put("center0", it.centerFreq0).put("center1", it.centerFreq1)
                    .put("standard", it.wifiStandard).put("capabilities", it.capabilities)
                    .put("operator", it.operatorFriendlyName?.toString()).put("venue", it.venueName?.toString())
                    .put("seen", it.timestamp)
                    .put(
                        "elements",
                        JSONArray(it.informationElements.map { e -> "${e.id}/${e.idExt}/${hex(e.bytes)}" }),
                    ),
            )
        }
        val joined = wifi.connectionInfo?.takeIf { it.networkId != -1 }?.let {
            JSONObject().put("ssid", it.ssid).put("bssid", it.bssid).put("level", it.rssi)
        }
        return JSONObject().put("asked", asked).put("updated", updated).put("joined", joined).put("aps", around)
    }

    @SuppressLint("MissingPermission", "NewApi") // the g55 has Android 16; the filters need 13
    private suspend fun bluetooth(): JSONObject {
        if (!context.has(BLUETOOTH_SCAN)) return JSONObject().put("error", "permission")
        val scanner = context.getSystemService(BluetoothManager::class.java).adapter?.bluetoothLeScanner
            ?: return JSONObject().put("error", "off")
        // Every different advert of each device, with its strongest signal.
        val found = ConcurrentHashMap<String, ScanResult>()
        var failed: Int? = null
        val callback = object : ScanCallback() {
            override fun onScanResult(type: Int, result: ScanResult) {
                val key = result.device.address + hex(result.scanRecord?.bytes)
                if (found.size >= MAX_ADVERTS && !found.containsKey(key)) return
                found.merge(key, result) { a, b -> if (b.rssi > a.rssi) b else a }
            }

            override fun onScanFailed(errorCode: Int) {
                failed = errorCode
            }
        }
        // With the screen off Android gives nothing to a scan without filters, so ask for "any of these".
        val filters = AD_TYPES.map { ScanFilter.Builder().setAdvertisingDataType(it).build() }
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanner.startScan(filters, settings, callback)
        try {
            delay(BLE_SCAN_MS)
        } finally {
            scanner.stopScan(callback)
        }
        val around = JSONArray()
        found.values.sortedByDescending { it.rssi }.forEach { result ->
            val record = result.scanRecord
            around.put(
                JSONObject().put("address", result.device.address).put("kind", kind(result.device))
                    .put("name", record?.deviceName ?: result.device.name).put("bond", result.device.bondState)
                    .put("rssi", result.rssi).put("power", record?.txPowerLevel?.takeIf { it != Int.MIN_VALUE })
                    .put("connectable", result.isConnectable).put("raw", hex(record?.bytes)),
            )
        }
        return JSONObject().put("failed", failed).put("adverts", around)
    }

    /** Whether the address will be the same tomorrow: phones and watches change theirs every 15 min or so. */
    private fun kind(device: BluetoothDevice): String {
        val type = if (Build.VERSION.SDK_INT >= 35) device.addressType else BluetoothDevice.ADDRESS_TYPE_UNKNOWN
        return when {
            type == BluetoothDevice.ADDRESS_TYPE_PUBLIC -> "public"
            type != BluetoothDevice.ADDRESS_TYPE_RANDOM -> "unknown"
            else -> when (device.address.substring(0, 2).toInt(16) shr 6) {
                3 -> "static"
                1 -> "changing"
                else -> "throwaway"
            }
        }
    }

    private fun hex(bytes: ByteArray?) = bytes?.joinToString("") { "%02x".format(it) }.orEmpty()

    private fun hex(buffer: ByteBuffer) = hex(ByteArray(buffer.remaining()).also { buffer.duplicate().get(it) })

    /** [uAh]: what is left in the battery, which moves much sooner than the level. */
    private fun battery(): JSONObject {
        val battery = context.getSystemService(BatteryManager::class.java)
        val state = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        return JSONObject().put("at", System.currentTimeMillis())
            .put("level", battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY))
            .put("uAh", battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER))
            .put("uA", battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW))
            .put("mV", state?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0))
            .put("plugged", state?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0)
            .put("screen", context.getSystemService(PowerManager::class.java).isInteractive)
    }

    private fun metres(from: Fix, to: Fix): Int {
        val result = FloatArray(1)
        Location.distanceBetween(from.point.lat, from.point.lon, to.point.lat, to.point.lon, result)
        return result[0].toInt()
    }

    @Synchronized
    private fun clean() {
        val now = System.currentTimeMillis() / 1000
        folder.listFiles()?.filter { isExpired(it.name, now) }?.forEach { it.delete() }
    }

    @Synchronized
    private fun write(line: JSONObject) {
        runCatching {
            val now = System.currentTimeMillis() / 1000
            clean()
            folder.mkdirs()
            File(folder, "${now / 3600}.jsonl").appendText("${line.put("t", now)}\n")
        }
    }
}
