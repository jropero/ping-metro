# AGENTS.md

ping-metro lets a family member see that an older person is fine. Her phone (Samsung A13) reports position, battery and signs of activity every 5 minutes to a PHP endpoint; the viewer's phone (moto g55) reads them back and gets alerts. She knows about it and agrees.

API, tests and deployment: [README.md](README.md). Phones: [DEVICE_INFO.md](DEVICE_INFO.md) (Samsung), [DEVICE_INFO_MOTO_G55.md](DEVICE_INFO_MOTO_G55.md).

## Rules (decided by the user)
- **Nothing is kept longer than 7 days**, on the server or on the phones, not even summaries without positions.
- **Never record which apps she uses** or what she does in them: only unlocks, seconds in use, charger, movement and steps.
- The permanent notification annoyed her (2026-12-26): she can remove it herself, by swiping it (gone until the service restarts) or for good with its channel switch, which the app offers. The app never hides it by itself, and stays visible as an app, with «Parar». With all of its notifications off it still records and sends nothing, because it could not ask for help. Otherwise it only notifies when she has to do something (`HelpNotice`).
- One sending key per phone, only for its own device name, plus `PING_READ_TOKEN`, which can only read, and one optional guest key that reads a single phone (`server/guest.sh`, 2026-12-27), so a helper does not see the user's own phones. The Samsung never gets the reading one. The shared `PING_TOKEN` goes away once both phones have their own.
- The repo is public: no keys, links, or names of people in it or in the APK.
- No beacons or other hardware, so no room detection.
- Never log or print positions or tokens (logcat, CI output, error messages). `device-dumps/` must stay free of serials and SIM numbers.
- The app's UI is in Spanish, with large text.

## Her habits (they shape the logic)
- The phone is in the bedroom at night and charges in the **living room**. She uses it daily but rarely carries it at home.
- So use in the morning only means awake. "Up" is steps or being plugged in, after 5:00.
- A quiet phone means "not used", never "she is in bed": word every message that way.

## Layout
- `server/public/`: `common.php` (tokens, database, deletion), `ping.php` (write), `reports.php` (read), `claim.php` (one-time code → the phone's own key), `setup.php` (pending setup step), `log.php` (the app's log, read with `server/log.sh`), `instalar.html` (the page she opens). `server/invite.sh` makes the link and `server/guest.sh` the guest key; both deploy with `server/deploy.sh`. A new column goes in `database()`'s upgrade list, both SQL column lists and the smoke test.
- `android/`: one app, two roles (`Role.SEND`, `Role.VIEW`). Sending does not depend on the role shown, so the moto plays both while developing.
  - Pure Kotlin, unit-tested: `Report`, `ReportQueue`, `UseCounter`, `FixPolicy`, `LogFile`, `Latest`, `Day` (route, stops, gaps, activity), `Alerts`, `Invite`, `MotionMeter`, `Baseline`, `Quiet` (nobody touches the phone: "not used today", "idle", "stopped while out" (45 min, on trial); limits set in the app), `KnockDetector`.
  - Knocks (on trial, 2026-12-27): `KnockWatch` reads the accelerometer only while the phone is carried (steps, or a minute after significant motion). Over 3 g and then 20 s still goes out as `knock`/`knock_at` and shows on the viewer's day page, and as a red tile on «ahora» for 24 h or until dismissed; the viewer gets one notification for each (up to 15 min late). **Nothing is shown on her phone** (decided by the user: he asks her later; for emergencies she has other ways). It never goes in the log.
  - Only knocks over the phone's own "high" shake (95 % of its reports, 7 days) reach the tile and the notification (decided by the user, 2026-12-29): `DeviceLatest.knockToTell`, with `usual_shake` from `reports.php`. From a ceiling up they always do, so that rough use never hides a fall: set per phone in «avisos» (3 to 10 g, 4 by default; 3 tells all). Apps before 0.12 get the server's choice, with 3.9 g (`ALWAYS_KNOCK`). The Samsung's sensor reads up to 8 g per axis: a higher ceiling might never be reached. With under 5 days measured, all of them do. The day page always lists every knock.
  - Movement (0.11, to calibrate the knocks, which give many false positives): `MotionMeter` sums up the readings `KnockWatch` takes anyway (seconds measured, average, peak, times over 3 g) in each report; shown in its own tile on «ahora» with a bar per hour (hardest shake, fixed scale 0-8 g so days and phones compare, line at the knock limit), and per day next to the steps. `Baseline` works out what is normal for each phone (usual, high = 95 %, highest) from the last 7 days, on a button of the day page; it is never stored, because of the 7-day rule. Each phone needs its own: the Samsung's after about a week of real use, not the motos'. It must never keep the sensor on longer. Knock limits are unchanged until there are some days of data.
  - Up to two homes per phone (`MAX_HOMES`), set in the viewer when that phone is there; they stay when its alerts are turned off.
  - The viewer can watch several phones at once (`PingState.watched`): homes, limits, alerts and notifications are all kept per phone (the user watches `a13` and his own for testing).
  - The silence alert is set per phone in «avisos» (20 min to 4 h, 30 min by default: 20 was too low for the user, 2026-12-29). Gaps on the day page and in `Quiet` still count from 20 min (`SILENT_AFTER_SECS`). The "away" notification has its own switch; the main page shows it anyway.
  - Both roles: `Notices` (channels, whether notifications can be seen).
  - Set up by link: `InviteScreen` (consent, then the key), `SenderScreen` (permissions; starts by itself).
  - Sender: `PingService` (reports), `ReportReceiver` (alarm every 5 min; starts the service only if it is not running, as every start posts the notification again), `BackupJob` (a job Android repeats every 15 min and keeps after a reboot, for when the alarms stop), `HelpNotice` (asks her to fix permissions, location or battery limits), `ActivityMonitor` (sensors, unlocks), `RestartReceiver` (reboot, app update).
  - Viewer: `ViewerScreen` (loads the data; pages ahora | día | avisos), `DayScreen` (its map only opens from the bar's «mapa» or by tapping a stop: decided by the user, 2026-12-29), `RouteMap` (MapLibre + OpenFreeMap, no key), `HourBars`, `AlertReceiver` (checks every 15 min).
  - Look: Windows Phone "Metro", always black. `Metro` (colours, Selawik font, tiles, tilt, app bar), `Pivot` (endless swipe between pages), `Ui` (text and buttons, also used by the sender). Reference: `docs/metro-ui.md` in the sibling project basel-transit.

## Traps
- Timers stop while the phone sleeps: reports and alert checks run from `setExactAndAllowWhileIdle`. The battery exemption is what allows exact alarms.
- Restarting the location service from the background needs "Permitir siempre".
- After a reboot nothing is sent until the phone is unlocked once. "Forzar detención" stops the app until it is opened.
- `minSdk` is 31 only for the rehearsal phone (moto g50, Android 12).
- The Samsung has no gyroscope and no sensor batching, and is 32-bit only: keep `armeabi-v7a` in any native library, and never sample the accelerometer all the time, only while it is carried (`KnockWatch`).
- The tilt detector is type 22, hidden from the SDK. On the moto it notices pick-ups without unlocking; not yet tested on the Samsung.
- The unlock (`USER_PRESENT`) is sent by SystemUI: its receiver must be `RECEIVER_EXPORTED`, or it never arrives.
- GPS only runs when the phone travelled (significant motion) or walked, not for a tilt alone, once more after it stops, and hourly (`FixPolicy`). In between, reports **repeat the last position** as current: `position=same` in the log.
- Phone makers' battery managers stop the app even with Android's battery exemption: on the moto, `com.motorola.batterycare` warned about Ping and it was killed ("Foreground kill", 2026-12-25 08:07). The next alarm brings it back; if that fails, see `BackupJob`.
- Each alarm is set by the one before, so one lost alarm used to end sending for good: on the g55, 2026-12-28, killed at 07:00:30, the alarm of 07:01 started the process but not the service, and nothing was sent until 19:35. Since 0.10 `PingService.start` sets the next alarm before anything else, and `PingService.resume` (`BackupJob`, opening the app, the alert check) starts it again. Never add a way to stop that leaves neither alarm nor job, except «Parar».
- The moto loses its Wi-Fi address at times (`IP_CONFIGURATION_LOST`, 2026-12-24 17:27 and 2026-12-25 02:00) and only reconnects when the screen turns on. With the screen off its background scan does not find the home network (also seen by turning Wi-Fi off and on). Mobile data must be on for reports to keep going; waiting reports are sent as soon as a network works.
- With a VPN on (the user's `uk.co.ekult.monitor` on the moto), the app only sees the VPN: Wi-Fi drops are not in the log and waiting reports go with the next report, not on reconnection.
- Use `plugged`, not `charging`: the latter turns false on the charger once the battery is full.
- The signing key (`~/.config/ping-metro/`, `android/keystore.properties`) is not in git. Losing it means reinstalling on her phone. Release builds have no `run-as`: use `server/log.sh`.
- Pushing changes to `server/**` or `deploy.yml` on `main` **deploys to the live server**.
- Deploy the server before an app that sends new fields: `ping.php` ignores the ones it doesn't know, so they would be lost.
- The server's SSH port sometimes doesn't answer: rerun the deploy before looking for a bug.
- GitHub rejects the user's private email: commits here use the noreply address in the local git config.

## Commands
- `bash server/tests/smoke.sh`
- `cd android && ./gradlew testDebugUnitTest lintDebug assembleDebug`, then `adb install -r app/build/outputs/apk/debug/app-debug.apk` (sending resumes by itself). For the g55, build with `./gradlew assembleDebug -PtestSigning` until it gets its own key: its app has the PC's debug key, and the normal build is refused (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`). Do not uninstall to get around it: that erases its key and data.
- `bash server/log.sh <device>` (asks for the reading token, so the user runs it): the log each phone sends hourly. Everything written with `Diary.note` ends up on the server, so the use alerts (`USE_ALERTS`) are left out of it.
- `adb shell run-as uk.co.ekult.ping cat files/log.txt` (debug builds): the app's own log (`Diary`, 7 days): starts and how it last ended, network, reports, alert checks. Never put positions, tokens or her use of the phone in it. `adb logcat -s PingMetro` shows the same but only goes back an hour or two.

## Status (2026-12-30)
- **Main goal now: debug the Samsung, and watch its battery use.** Installed by link on 2026-12-30: it shows «Funcionando» and appears on the g55. Before the link, the app had been set up with a key the server refused («La clave no es correcta»); a new link fixed it without uninstalling.
- Samsung, first log (2026-12-30, 8 h, v0.13 release build): 102 reports, never more than about 5 min apart, also in deep sleep; not stopped once after setup; permissions and battery exemption right; 13 GPS starts, mostly the hourly one. The `reason=13 … SPEG` stop just before setup looks like part of Samsung's installation; it did not happen again.
  - Battery at rest: no drop in almost 2 h, with a report every 5 min and 4 GPS starts. It fell 9 to 22 % per hour at other times, with the same reports, hardly any GPS and no sign of the movement that turns the accelerometer on: probably the phone in use, not confirmed (the log leaves out screen use on purpose).
  - Its accelerometer reads up to 8 g per axis: keep its knock ceiling in «avisos» at 8 or lower.
- Samsung, still to check (use the name shown on the g55 for `server/log.sh`):
  - Battery on a walk, the main suspect: the accelerometer keeps the phone awake for 2 min after each step (`KnockWatch`), and there was no walk in the first log. Compare the drop per hour (`battery=` in the `report:` lines) with `motion_secs` in the reports. Also a whole night off the charger, and Ping's share in Settings > Battery on her phone, as there is no figure from before Ping. Do not add anything that keeps the sensors, GPS or CPU on longer until this is known.
  - Gaps over a whole night. The user was told that Ping is in «Never sleeping apps» (2026-12-30), but has not seen it: if there are gaps, check that first.
  - Unlocks and tilt arrive; false knocks.
- Working on the moto: sending, also in simulated deep sleep and after a reboot; viewer. Built but not yet confirmed by the user: day map, activity summary, alerts, Metro viewer.
- Overnight test passed on the moto (2026-12-26): no report lost, longest gap 9 min.
- Install by link rehearsed on the moto g50 (2026-12-26) with v0.3: page, consent, permissions, start, and the pending step shown on the g55.
- Update by link from v0.3 to v0.4 keeps key and permissions, and sending resumes by itself; a second link replaces the key; the log is readable with `server/log.sh` (all on the g50, 2026-12-26).
- The g55 still has a build signed with the PC's debug key and sends with `PING_TOKEN`. Before deleting that token, give it its own key: uninstall, `bash server/invite.sh moto-g55 <name> --viewer`, and type the reading token again.
- v0.7 published (2026-12-27): v0.6 plus fewer GPS starts. Updated over 0.4 on the g50 by cable (2026-12-27): key and permissions kept, starts by itself, first report stored. Not tried by link. With notifications off it sent nothing, as intended, and resumed once they were on. After switching the g50 on, Ping took about 4 min to start.
- v0.9 published (2026-12-27): alerts for several phones. A real knock on the g50 (13.6 g onto a mattress) was detected with v0.8, and shown and notified on the g55; "stopped while out" not yet seen for real.
- v0.8: knocks, "stopped while out", two homes.
- A second viewer needs no link: install from `instalar.html`, choose «Ver la ubicación de otro» and type `PING_READ_TOKEN`. Alerts and homes are set on each viewer.
- v0.10 published (2026-12-28, on the g55 as a debug build; the release build has not run on a phone yet): survives a lost alarm, and a position search that never answers. **Install this or later on the Samsung, never an earlier one.**
- v0.11 published (2026-12-29): movement measured, with bars per hour and the 7-day baseline; its release build runs on the g50, the g55 has the same code as a debug build. First real walk (g50, 1 min): 2.4 g at most. A restart of the app loses what was measured since the last report. **Install this or later on the Samsung**, for its own baseline. The device `test` on the server is invented data.
- v0.12 published (2026-12-29): only the viewer changes (knock ceiling, silence limit and "away" switch per phone in «avisos»). The knock filter has not worked on real data yet: it needs 5 days measured.
- v0.13 published (2026-12-29): only the viewer changes («día» always starts with the list; the bar's «mapa» opens the day's map inside the app). Tried on the g55 as a debug build; the release build runs on the Samsung.
- On the Samsung: Settings > Battery > Background usage limits > «Never sleeping apps» > add Ping. The app cannot do or check this itself. «Forzar detención» and a phone that is off still stop it: only the viewer's silence alert tells.
- Pending: after about a week of real days, check the limits of the use alerts (10:30, 5 h between 9 and 22) against her habits, usual times, and maybe "She's up". Idea, not decided: a "Llámame" button on her phone.
- Fewer GPS starts: a tilt alone no longer counts (2026-12-27, on the g55 since 14:45, not yet measured). To do after measuring it: none while on the same Wi-Fi. Plan in [IDEAS.md](IDEAS.md).
- Unlocks never reached the app before 1d74108 (2026-12-24 19:49), so first and last use are wrong until then. Fixed and confirmed on the moto; not yet on the Samsung.
- Not checked: whether the hosting company keeps access logs (IP, times, and the device and dates in `reports.php`'s query) or backups of the database for more than 7 days.
- `PING_TOKEN` was shared in a chat: delete the secret and deploy once the g55 has its own key.
