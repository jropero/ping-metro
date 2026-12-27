# Ideas

## Fewer GPS starts (to do, noted 2026-12-27)

**Why.** `FixPolicy` works while the phone lies still: about one GPS start an hour at night (moto, 26 Dec, 01:00-08:00: 8 of 84 reports). By day it hardly ever counts as still (27 Dec, 08:00-13:07: 41 of 59), partly because a tilt counts as "moved". Picking the phone up costs two starts: that report and the one after it stops.

Do it as two separate changes, so each can be measured.

### 1. A tilt alone no longer turns the GPS on
**Built 2026-12-27, on the g55 since 14:45, not yet measured.**

- `ActivityMonitor`: keep two flags, `moved` (tilt or significant motion, as now) and `travelled` (significant motion only). `Seen` carries both.
- `PingService.report()`: pass `seen.travelled || walked || !activity.noticesMovement` to `shouldLook`.
- **Keep sending `moved` as now**: `Quiet` and `Day` use it as a sign that somebody touched the phone, so the alerts depend on it.
- Unchanged: steps, the extra look after stopping, the hourly look, and the retry after 15 min without a good position.
- Risk: a very smooth ride that only the tilt sensor notices. The position is then up to an hour old. The Samsung has the significant motion sensor, but check there that it fires: walk, and go by car or bus.
- Expect a modest saving: in one hour on the moto, 2 of 7 starts came from a tilt alone.

### 2. No GPS while the phone stays on the same Wi-Fi
- Rule: skip the GPS if the last position was good (50 m or better) and the phone has been on the same Wi-Fi, without a break, since that position was found. This also covers walking around at home, which change 1 does not.
- Keep the hourly look. It limits the damage when the Wi-Fi itself travels: a phone's hotspot, a bus or a train.
- After a lost connection or a different access point, look as usual.
- `FixPolicy` stays pure: give `shouldLook` a "same Wi-Fi since the last position" value and test it there.
- Which Wi-Fi: `WifiInfo` from `NetworkCapabilities.transportInfo` in the existing `connection` callback. It is only filled in with `FLAG_INCLUDE_LOCATION_INFO` (API 31, our `minSdk`), precise location permission and location on. If the BSSID is missing or hidden (`02:00:00:00:00:00`), look as usual.
- **The BSSID and the network name say where she lives**: only in memory, never in `Diary` (it goes to the server), logcat, reports or the repo.
- VPN: the moto runs one (`uk.co.ekult.monitor`), and then Ping only sees the VPN, so the rule does nothing there. The phone Ping is really for has no VPN: do not add code for it. **Test this change with the VPN off, or on the Samsung.**

### Check
- Unit tests in `FixPolicyTest`: only a tilt; steps; same Wi-Fi with steps; changed or lost Wi-Fi; hourly look on the same Wi-Fi; bad position on the same Wi-Fi.
- On the phone: count `position=new` against `position=same` in the log for a normal day, before and after.
- That the day map still shows a real outing from its start, and that the "not used" alerts behave as before.
