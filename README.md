# ping-metro

An Android phone reports its position and battery every few minutes to a small PHP endpoint.
Another phone reads them back. Sender: [DEVICE_INFO.md](DEVICE_INFO.md); viewer and development
phone: [DEVICE_INFO_MOTO_G55.md](DEVICE_INFO_MOTO_G55.md). The app is in `android/`.

## Sending

`POST https://ekult.co.uk/ping/ping.php`, header `X-Ping-Token: <sending key>`, JSON body.
The key is the phone's own (see Installing), valid only for its `device`, or the shared `PING_TOKEN`.

| Field | Required | Value |
|---|---|---|
| `device` | yes | 1-32 of `a-z 0-9 -` |
| `id` | yes | unique per report, 8-64 of `A-Z a-z 0-9 -` (a UUID); reuse it when retrying |
| `at` | yes | when it was measured, Unix time in seconds |
| `lat`, `lon` | no | degrees, both or neither; repeated while the phone lies still |
| `accuracy` | no | metres |
| `battery` | no | 0-100 |
| `charging` | no | `true` / `false` |
| `steps` | no | step counter value |
| `plugged` | no | `true` while on a charger |
| `moved` | no | `true` if the phone was moved since the previous report |
| `unlocks` | no | times unlocked since the previous report |
| `screen_secs` | no | seconds in use (screen on and unlocked) since the previous report |
| `version` | no | version code of the app |
| `knock`, `knock_at` | no | hard knock followed by stillness (on trial): peak in thousandths of g, and when; both or neither |

`200` means stored (`duplicate: true` if it already was). `400`, `401` and `413` will not succeed on
a retry; `500` and `503` may.

Reports go to `ping-data/ping.sqlite`, next to `public_html` and so not reachable from the web.
**Reports older than 7 days are deleted**, positions included: on every report, on every read, and
once a day by `.github/workflows/cleanup.yml` in case both phones go silent. There is no backup.

## Reading

`GET https://ekult.co.uk/ping/reports.php`, header `X-Ping-Token: <PING_READ_TOKEN>` (the sending
token gets a `401`, so the sender's phone cannot read positions).

- No parameters: `{"now": …, "latest": [{"device", "report", "position", "knock"}], "setup": […]}`, one entry per device.
  `setup` lists the phones being set up that have not sent yet: `{"device", "step", "at"}`.
  `knock` is the newest knock of the last 24 hours, `{"at", "mg"}`, or `null`.
  `report` is the newest report, `position` the newest one with a position (or `null`).
- `?device=a13&from=…&to=…` (Unix seconds, `to` exclusive, at most 32 days):
  `{"now": …, "reports": […]}`, oldest first.

## Log

`log.php` keeps the app's own log for 7 days: starts and how it last ended, network, failed sends,
permissions and battery limits, crashes. Never positions, keys or use of the phone. The app sends new
lines after a start, once an hour and when the connection returns. To read it:
`bash server/log.sh <device>` (asks for `PING_READ_TOKEN`).

## Installing on a phone, without a cable

1. Once: `bash android/new-signing-key.sh`, and back up the two files it names.
2. Publish the app: raise `versionCode` and `versionName`, then
   `cd android && ./gradlew assembleRelease`, copy the APK to `ping.apk` and
   `gh release create v<versionName> ping.apk`. The page always offers the latest release.
3. `bash server/invite.sh <device> <name>` prints a link to send. It is valid for 7 days and one phone.

The page (`instalar.html`) installs the app and opens it with the one-time code. The app says what it
shares and with whom; on yes, it makes its own key and registers it with the code (`claim.php`, which
keeps only the hash). It then asks for the permissions, tells `setup.php` which one is pending, and
starts. To update, open any of these links again and tap «Instalar»: keys and settings stay.

To cancel a phone's key, make a new link for the same device and use it.

## Test

`bash server/tests/smoke.sh` (needs `php-cli`, `php-sqlite3` and `jq`).

App: `cd android && ./gradlew testDebugUnitTest lintDebug assembleDebug`.

## Deployment

`.github/workflows/deploy.yml` tests and deploys `server/public/` on every push to `main` that
touches `server/`, or by hand with `gh workflow run deploy.yml`.

- Secrets: `SSH_HOST`, `SSH_PORT`, `SSH_USER`, `SSH_KEY`, `PING_READ_TOKEN`, `PING_TOKEN` (optional:
  without it only phones with their own key can send), `PING_INVITE` (written by `server/invite.sh`)
- Variables: `SSH_HOST_FP`, `DEPLOY_PATH` (must end in `/public_html/ping`; the deploy deletes
  anything else in that folder)

To change one of these tokens, set its secret again, run the workflow and update the phone that uses it.
