# ping-metro — Target device technical sheet

Captured via `adb` on 2026-12-21. Raw (sanitized) dumps in `device-dumps/`
(`getprop.txt`, `sensors.txt`, `features.txt`). Serial/IMEI and location history intentionally not stored.

## 1. Device

| Item | Value |
|---|---|
| Model | **Samsung Galaxy A13** — `SM-A137F` (device `a13ve`, product `a13venseea`) |
| Android | **14** (API **34**), One UI **6.1** (`ro.build.version.oneui=60100`) |
| Build | `UP1A.231005.007.A137FXXSCEZB1` |
| Security patch | 2026-02-05 |
| First API level | 31 (shipped with Android 12) · vendor API 31 |
| SoC | MediaTek Helio G80 (`MT6769V/CT`, platform `mt6768`) |
| **CPU ABI** | **32-bit only: `armeabi-v7a`, `armeabi`** (`zygote32`, abilist64 empty) — see §6 |
| RAM | 3.6 GB total (`MemTotal 3779816 kB`); ~0.7 GB available at capture → low-RAM, apps get killed |
| Storage | 109 GB /data, 72 GB free |
| Screen | 1080×2408, physical density 450 dpi, **override density 480** (xxhdpi) |
| GPU | OpenGL ES 3.2 (AEP), Vulkan 1.1 |
| Battery | Li-ion, ~5000 mAh class (charge counter 3.41 Ah at 68%), health GOOD |
| Locale / region | `es-ES`, CSC SPAIN, EEA device · carrier: simyo |
| Biometrics | fingerprint (side), face |
| Knox | v30, Knox SDK API level up to 37, not device-owner |

## 2. Sensors (17 HW sensors)

| Sensor | Vendor / chip | Android type | Mode | Rate | Wake-up | Permission |
|---|---|---|---|---|---|---|
| Accelerometer | STM **LIS2DLC12** | `TYPE_ACCELEROMETER` (1) | continuous | 6.25–**200 Hz** | no | — |
| Magnetometer | AKM **AK09918C** | `TYPE_MAGNETIC_FIELD` (2) | continuous | 6.25–100 Hz | no | — |
| Magnetometer uncal. | AK09918C | `TYPE_MAGNETIC_FIELD_UNCALIBRATED` (14) | continuous | 6.25–100 Hz | no | — |
| Significant Motion | Samsung | `TYPE_SIGNIFICANT_MOTION` (17) | one-shot | — | **yes** | — |
| Step Detector | Samsung | `TYPE_STEP_DETECTOR` (18) | special | — | no | `ACTIVITY_RECOGNITION` |
| Step Counter | Samsung | `TYPE_STEP_COUNTER` (19) | on-change | — | no | `ACTIVITY_RECOGNITION` |
| Tilt Detector | Samsung | `TYPE_TILT_DETECTOR` (22, hidden) | special | — | yes | — |
| Pick Up Gesture | Samsung | type 25 (system) | one-shot | — | yes | — |
| Device Orientation | Samsung | type 27 (system), + wake-up variant | on-change | — | no / yes | — |
| GeoMagnetic Rotation Vector | Samsung (virtual) | `TYPE_GEOMAGNETIC_ROTATION_VECTOR` (20) | continuous | ≤100 Hz | no | — |
| Orientation (deprecated) | Samsung (virtual) | `TYPE_ORIENTATION` (3) | continuous | ≤100 Hz | no | — |
| Proximity (Ear Hover, ProToS Lite) | Samsung | `TYPE_PROXIMITY` (8) | on-change | — | yes | — |
| Grip sensor | IMAGIS ISG6320 | Samsung 65560 (SAR) | on-change | — | yes | — |
| Camera Light Sensor | Samsung | Samsung 65604 (non-standard) | on-change | ≤5 Hz | no | — |
| Others (Scontext, Wake Up Motion, ProToS Motion, SBM, Hover Proximity, Grip Notifier, LP Scan State, Motion Sensor) | Samsung | Samsung private types | — | — | — | mostly `com.samsung.permission.SSENSOR` (not available to 3rd-party apps) |

**Missing — important for design:**
- ❌ **No gyroscope** → no `TYPE_GYROSCOPE`, `TYPE_ROTATION_VECTOR`, `TYPE_GAME_ROTATION_VECTOR`, `TYPE_LINEAR_ACCELERATION`, `TYPE_GRAVITY` (9-axis fusion disabled).
  Fall detection must be **accelerometer-only** (free-fall dip + impact peak + post-impact stillness; compute gravity with a low-pass filter yourself).
- ❌ No barometer (no altitude/floor change from pressure; GNSS altitude only).
- ❌ No standard ambient light sensor (`TYPE_LIGHT`), no heart-rate, no temperature/humidity.
- ❌ **No sensor batching** (FIFO = 0 on all sensors): continuous accelerometer sampling requires the CPU awake → keep rates low (e.g. 25–50 Hz) in a foreground service, or rely on Significant Motion / step counter to wake up.

## 3. Location

| Item | Value |
|---|---|
| GNSS chip | **MediaTek MT6631** (`MTK_MNLD`) |
| Constellations used | **GPS, GLONASS, BeiDou, Galileo** |
| Dual-frequency (L5/E5a) | **No** (0 L5 reports) → typical accuracy 3–15 m outdoors, worse in urban canyons/indoors |
| GNSS capabilities | MSB, MSA (A-GPS), raw measurements, navigation messages, LOW_POWER_MODE, satellite blocklist, measurement corrections |
| Providers | `gps` (High power, satellite, bearing/speed/altitude), `network` (GMS), `fused` (GMS), `passive` |
| Fused Location Provider | ✅ Google Play services **26.49.34** — use `FusedLocationProviderClient` |
| Geofencing / Activity Recognition | ✅ available via GMS (`geofencer_provider`, `activity_recognition_provider`) |
| Location HW batching | disabled (`mBatchingEnabled=false`) |
| Location setting | ON at capture |
| Typical observed fused accuracy | hAcc ≈ 13 m |

## 4. Connectivity & other features

- **Telephony**: GSM, data, calling, SMS (`telephony.messaging`), IMS/VoLTE → SMS fallback alerts possible (`SEND_SMS`, restricted by Play policy).
- **Wi-Fi**: 2.4/5 GHz, Wi-Fi Direct, Passpoint.
- **Bluetooth**: Classic + **BLE**, GATT enabled, A2DP/AVRCP. No LE Audio. (BLE beacon/panic button possible.)
- **NFC**: yes (HCE, HCE-F, UICC, MIFARE) → NFC tags at home/door possible.
- USB host + accessory. Microphone, front/back camera, flash.
- Hardware keystore (attestation) available.

## 5. Software environment

| Item | Value |
|---|---|
| Google Play services | 26.49.34 |
| Android System WebView | 159.0.8154.107 |
| Health Connect | ✅ (`com.google.android.healthconnect.controller`) — built into Android 14 |
| Google Fit | installed (`com.google.android.apps.fitness`) |
| Samsung Health | **not installed** |
| Samsung Galaxy Wearable | stub only (no watch paired) |
| Doze | light + deep enabled (standard) |
| Battery saver | off at capture |

## 6. Development implications / checklist

1. **Build for `armeabi-v7a`!** The OS is 32-bit only, despite the 64-bit SoC.
   - Kotlin/Java only: no problem.
   - Flutter: build with `--target-platform android-arm` (or a fat APK); an arm64-only APK **will not install**.
   - React Native / NDK libs: make sure `armeabi-v7a` is in `abiFilters`. Some recent libraries ship arm64 only — check before choosing.
   - Emulator for dev: use an **API 34 image** (x86_64 is fine for logic), but test fall-detection logic without gyroscope.
2. **Target / compile SDK**: device is API 34 → `minSdk` ≤ 34 (suggest 26+), `targetSdk` 34/35.
3. **Permissions needed** (API 34 rules):
   - `ACCESS_FINE_LOCATION` + `ACCESS_COARSE_LOCATION`, then separately `ACCESS_BACKGROUND_LOCATION` ("Allow all the time" — user must pick in Settings).
   - `FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_LOCATION` (and `FOREGROUND_SERVICE_HEALTH` if using sensors for activity), `foregroundServiceType="location|health"` in the manifest.
   - `ACTIVITY_RECOGNITION` (step counter/detector, Activity Recognition API).
   - `POST_NOTIFICATIONS` (required for the foreground service notification on 13+).
   - `RECEIVE_BOOT_COMPLETED` (restart after reboot), `WAKE_LOCK`, `INTERNET`.
   - `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` (allowed for this use case, but explain it).
   - Optional: `SEND_SMS` / `CALL_PHONE` for SOS, `SCHEDULE_EXACT_ALARM` / `USE_EXACT_ALARM` for heartbeats.
4. **Samsung background killing (One UI 6.1)** is the #1 risk with 3.6 GB RAM:
   - On the phone: Settings → Apps → ping-metro → Battery → **Unrestricted**.
   - Settings → Battery → Background usage limits → add to **"Never sleeping apps"**, and turn off "Put unused apps to sleep".
   - Lock the app in Recents (long-press icon → "Keep open") as extra protection.
   - Implement a **heartbeat** (server-side "no ping in X min" alert) so you notice when the app has been killed.
5. **Energy strategy** (no batching, no gyro): use FLP `PRIORITY_BALANCED_POWER_ACCURACY` with 1–5 min intervals while stationary, then switch to `PRIORITY_HIGH_ACCURACY` when Activity Recognition or Significant Motion reports movement. Geofences for "home/safe zone" exits.
6. **Fall detection**: accelerometer at ~50 Hz in the foreground service, `SENSOR_DELAY_GAME`; threshold-based (|a| < ~0.5 g, then > ~2.5–3 g, then stillness for 10–30 s) followed by a cancellable countdown before alerting.
7. **Screen** is xxhdpi 1080×2408 (20:9 aspect ratio). For an elderly user: large fonts, big SOS button, high contrast. Respect system font scale.

## 7. Hardware analysis — report every 5 minutes to a PHP server

### Phone hardware per report

| Hardware | Needed? | What it's for |
|---|---|---|
| **GPS chip (GNSS)** | ✅ Yes | Position outdoors. One fix every 5 min, ~5–20 s of GPS each time |
| **Wi-Fi / cell location (network)** | ✅ Yes | Position indoors, where GPS doesn't work. Fused location blends it with GPS |
| **Mobile data / Wi-Fi** | ✅ Yes | Sending to the PHP server (HTTPS) |
| **Battery sensor** | ✅ Yes | Battery level + charging state in each report |
| **Step counter** | ✅ Recommended | Steps since last report = activity sign. Almost free |
| **Significant motion** | ✅ Recommended | Wakes the app when movement starts; skip GPS while still |
| **Accelerometer** | ⚠️ Optional | Only for fall detection. No batching → keeps CPU awake, costs battery |
| Magnetometer, proximity, grip, NFC, Bluetooth, camera | ❌ No | Not needed |

- **Data**: ~300–500 B JSON + ~3–5 KB HTTPS overhead × 288 requests/day ≈ **1–1.5 MB/day, ~45 MB/month**.
- **Battery**: GPS fix every 5 min + always-on service → **~1.5–2 days** on 5000 mAh. Plan to charge every night.
- **Non-hardware limit**: WorkManager minimum is 15 min and Doze delays alarms → use a **foreground service** requesting location every 5 min and sending each report as it arrives.

### Server (PHP)

Load: 288 requests/day per phone (~0.003 req/s).

| Resource | Minimum | Notes |
|---|---|---|
| CPU / RAM | 1 vCPU, 512 MB–1 GB | Shared hosting is enough, even for hundreds of phones |
| Storage | ~20–30 MB per phone per year | ~200 B per row (MySQL/MariaDB or SQLite) |
| Software | PHP 8.x, MySQL/MariaDB or SQLite, HTTPS (Let's Encrypt) | Android blocks plain HTTP by default; location data must be encrypted |
| Cron | Yes | Alert when no report received in 15 min (phone off, app killed, no signal) |
| Uptime | Always on, public address | Phone must reach it at any hour |

**Recommendation**: cheap shared PHP hosting with cron + MySQL, or the smallest VPS (~€3–5/month). Not the MacBook (sleeps; UFW only opens KDE Connect ports). A Raspberry Pi at home works but needs dynamic DNS + port forwarding.

## 8. Reconnecting the device later

```bash
adb devices -l                         # should show R58W… as "device"
# Wireless debugging (Android 11+): Settings → Developer options → Wireless debugging → Pair
adb pair <ip>:<pair-port>              # enter the code shown
adb connect <ip>:<port>
adb logcat -s PingMetro                # app logs
adb shell dumpsys sensorservice        # re-check sensors
adb shell dumpsys deviceidle force-idle   # test Doze behaviour
adb shell dumpsys deviceidle unforce
```
