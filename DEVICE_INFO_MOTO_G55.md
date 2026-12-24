# ping-metro — Viewer and development phone

Captured via `adb` on 2026-12-24. Dumps in `device-dumps/moto-g55/` (`getprop.txt`, `sensors.txt`,
`features.txt`); serial, SIM and eSIM numbers are redacted and location history was not stored.

**Role:** the phone that will show the data sent by the older person's phone (Samsung A13,
[DEVICE_INFO.md](DEVICE_INFO.md)). During development it also plays the sender.

## Device

| Item | Value |
|---|---|
| Model | **Motorola moto g55 5G** (device `taipei`, product `taipei_g_sysen`) |
| Android | **16** (API **36**), build `W1UTS36.51-39-5` |
| Security patch | 2026-11-01 |
| First API level | 34 · vendor API 31 |
| SoC | MediaTek `MT6855`, 8 cores (up to 2.5 GHz) |
| CPU ABI | **64-bit**: `arm64-v8a`, also `armeabi-v7a`, `armeabi` |
| RAM | 7.8 GB total (`MemTotal 7783636 kB`), 3.3 GB available at capture |
| Storage | 227 GB /data, 159 GB free |
| Screen | 1080×2400, density 400, up to 120 Hz |
| Battery | Li-ion, health good (charge counter 3.41 Ah at 68 %, so ~5000 mAh) |
| Locale | `es-ES` |
| Play services / WebView | 26.49.34 / 159.0.8154.107 |
| Google Maps | installed (26.50.01) |
| Doze | light + deep enabled |

## Sensors (38 hardware sensors)

| Sensor | Chip / vendor | Rate | Batching |
|---|---|---|---|
| Accelerometer | InvenSense ICM456xy | 12.5–400 Hz | yes (4500 events) |
| Gyroscope | InvenSense ICM456xy | 12.5–400 Hz | yes (4500) |
| Magnetometer | Memsic MMC5603 | 5–50 Hz | yes (4500) |
| Ambient light | Sensortek STK3A5x | on change | no |
| Proximity | Sensortek STK3A5x | on change, wake-up | yes |
| Gravity, linear acceleration, rotation vectors | MediaTek (virtual) | 50–200 Hz | some |
| Step counter / step detector | MediaTek | on change / per step | no / yes |
| Significant motion, tilt | MediaTek | wake-up | no |
| Flat up/down, stowed, chop, glance… | Motorola private | — | no |

Location: GNSS (`MTK_MNLD`), network, fused and passive providers. Dual-frequency (L5) is unknown:
no satellite data had been processed at capture.

## Differences that matter when testing for the Samsung A13

- The Samsung has **no gyroscope, no light sensor and no sensor batching**. Code that needs any of
  them works here and fails there.
- The Samsung is **32-bit only**: any native library must include `armeabi-v7a`.
- The Samsung has half the RAM and Samsung's own background killing. Running all night here does
  not prove it will there; repeat the overnight test on the real phone.
- Android 16 here, Android 14 there: test permissions and background starts on both.
- Battery use measured here does not carry over.
