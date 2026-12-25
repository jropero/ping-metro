# ping-metro

An Android phone reports its position and battery every few minutes to a small PHP endpoint.
Another phone reads them back. Sender: [DEVICE_INFO.md](DEVICE_INFO.md); viewer and development
phone: [DEVICE_INFO_MOTO_G55.md](DEVICE_INFO_MOTO_G55.md). The app is in `android/`.

## Sending

`POST https://ekult.co.uk/ping/ping.php`, header `X-Ping-Token: <PING_TOKEN>`, JSON body:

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

`200` means stored (`duplicate: true` if it already was). `400`, `401` and `413` will not succeed on
a retry; `500` and `503` may.

Reports go to `ping-data/ping.sqlite`, next to `public_html` and so not reachable from the web.
**Reports older than 7 days are deleted**, positions included: on every report, on every read, and
once a day by `.github/workflows/cleanup.yml` in case both phones go silent. There is no backup.

## Reading

`GET https://ekult.co.uk/ping/reports.php`, header `X-Ping-Token: <PING_READ_TOKEN>` (the sending
token gets a `401`, so the sender's phone cannot read positions).

- No parameters: `{"now": …, "latest": [{"device", "report", "position"}]}`, one entry per device.
  `report` is the newest report, `position` the newest one with a position (or `null`).
- `?device=a13&from=…&to=…` (Unix seconds, `to` exclusive, at most 32 days):
  `{"now": …, "reports": […]}`, oldest first.

## Test

`bash server/tests/smoke.sh` (needs `php-cli`, `php-sqlite3` and `jq`).

App: `cd android && ./gradlew testDebugUnitTest lintDebug assembleDebug`.

## Deployment

`.github/workflows/deploy.yml` tests and deploys `server/public/` on every push to `main` that
touches `server/`, or by hand with `gh workflow run deploy.yml`.

- Secrets: `SSH_HOST`, `SSH_PORT`, `SSH_USER`, `SSH_KEY`, `PING_TOKEN`, `PING_READ_TOKEN`
- Variables: `SSH_HOST_FP`, `DEPLOY_PATH` (must end in `/public_html/ping`; the deploy deletes
  anything else in that folder)

To change a token, set its secret again, run the workflow and update the phone that uses it.
