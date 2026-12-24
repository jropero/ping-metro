# ping-metro

An Android phone reports its position and battery every few minutes to a small PHP endpoint.
Only the endpoint exists so far. Target phone: [DEVICE_INFO.md](DEVICE_INFO.md).

## Endpoint

`POST https://ekult.co.uk/ping/ping.php`, header `X-Ping-Token: <PING_TOKEN>`, JSON body:

| Field | Required | Value |
|---|---|---|
| `device` | yes | 1-32 of `a-z 0-9 -` |
| `id` | yes | unique per report, 8-64 of `A-Z a-z 0-9 -` (a UUID); reuse it when retrying |
| `at` | yes | when it was measured, Unix time in seconds |
| `lat`, `lon` | no | degrees, both or neither |
| `accuracy` | no | metres |
| `battery` | no | 0-100 |
| `charging` | no | `true` / `false` |
| `steps` | no | step counter value |

`200` means stored (`duplicate: true` if it already was). `400`, `401` and `413` will not succeed on
a retry; `500` and `503` may.

Reports go to `ping-data/ping.sqlite`, next to `public_html` and so not reachable from the web.
There is no backup and nothing is deleted automatically.

## Test

`bash server/tests/smoke.sh` (needs `php-cli` and `php-sqlite3`).

## Deployment

`.github/workflows/deploy.yml` tests and deploys `server/public/` on every push to `main` that
touches `server/`, or by hand with `gh workflow run deploy.yml`.

- Secrets: `SSH_HOST`, `SSH_PORT`, `SSH_USER`, `SSH_KEY`, `PING_TOKEN`
- Variables: `SSH_HOST_FP`, `DEPLOY_PATH` (must end in `/public_html/ping`; the deploy deletes
  anything else in that folder)

To change the token, set `PING_TOKEN` again, run the workflow and update the phone.
