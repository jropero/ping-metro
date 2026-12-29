#!/usr/bin/env bash
# Runs the endpoints under PHP's built-in server, in a copy of the live folder layout.
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
port="${PORT:-8098}"
url="http://127.0.0.1:$port/ping/ping.php"
send_url="$url"
read_url="http://127.0.0.1:$port/ping/reports.php"
token=smoke-test-token
read_token=smoke-read-token
site="$(mktemp -d)"
server=
trap '[ -z "$server" ] || kill "$server" 2>/dev/null || true; rm -rf "$site"' EXIT

mkdir -p "$site/public_html/ping" "$site/ping-data"
cp -r "$here/../public/." "$site/public_html/ping/"
db="$site/ping-data/ping.sqlite"

php -S "127.0.0.1:$port" -t "$site/public_html" > "$site/server.log" 2>&1 &
server=$!
for _ in $(seq 1 50); do
  curl -s -m 2 -o /dev/null "$url" && break
  sleep 0.1
done
kill -0 "$server" 2>/dev/null || { cat "$site/server.log" >&2; exit 1; }

passed=0
# expect <name> <status> <curl args...>
expect() {
  local name="$1" want="$2" got
  shift 2
  got="$(curl -s -m 10 -o "$site/out" -w '%{http_code}' "$@" "$url")"
  if [ "$got" != "$want" ]; then
    echo "FAIL $name: expected $want, got $got: $(cat "$site/out")" >&2
    cat "$site/server.log" >&2
    exit 1
  fi
  passed=$((passed + 1))
}
post() { expect "$1" "$2" -H "X-Ping-Token: $token" --data-binary "$3"; }
same() {
  if [ "$2" != "$3" ]; then
    echo "FAIL $1: expected '$3', got '$2'" >&2
    exit 1
  fi
  passed=$((passed + 1))
}
query() { php -r '$d = new PDO("sqlite:" . $argv[1]); echo implode("|", $d->query($argv[2])->fetch(PDO::FETCH_NUM));' "$db" "$1"; }

now="$(date +%s)"
base="\"device\":\"a13\",\"at\":$now"

expect 'no token configured' 503 -d '{}'
printf '%s' "$token" | sha256sum | cut -d' ' -f1 > "$site/ping-data/token.sha256"

expect 'GET' 405
expect 'no token' 401 -d '{}'
expect 'wrong token' 401 -H 'X-Ping-Token: nope' -d '{}'
post 'not JSON' 400 'hello'
post 'JSON list' 400 '[]'
post 'missing device' 400 "{\"id\":\"report-0001\",\"at\":$now}"
post 'bad device' 400 "{\"device\":\"../x\",\"id\":\"report-0001\",\"at\":$now}"
post 'missing id' 400 "{$base}"
post 'missing at' 400 '{"device":"a13","id":"report-0001"}'
post 'at in the future' 400 "{\"device\":\"a13\",\"id\":\"report-0001\",\"at\":$((now + 200000))}"
post 'lat out of range' 400 "{$base,\"id\":\"report-0001\",\"lat\":91,\"lon\":0}"
post 'lat as text' 400 "{$base,\"id\":\"report-0001\",\"lat\":\"40\",\"lon\":0}"
post 'lat without lon' 400 "{$base,\"id\":\"report-0001\",\"lat\":40}"
post 'bad battery' 400 "{$base,\"id\":\"report-0001\",\"battery\":101}"
post 'bad charging' 400 "{$base,\"id\":\"report-0001\",\"charging\":1}"
post 'too large' 413 "{\"x\":\"$(head -c 9000 /dev/zero | tr '\0' x)\"}"
same 'nothing stored by rejected requests' "$([ -e "$db" ] && echo yes || echo no)" no

full="{$base,\"id\":\"report-0001\",\"lat\":40.4,\"lon\":-3.7,\"accuracy\":13,\"battery\":68,\"charging\":false,\"steps\":1200}"
post 'full report' 200 "$full"
same 'full report answer' "$(cat "$site/out")" '{"ok":true,"duplicate":false}'
post 'retry of the same report' 200 "$full"
same 'retry answer' "$(cat "$site/out")" '{"ok":true,"duplicate":true}'
post 'report without position' 200 "{$base,\"id\":\"report-0002\",\"battery\":67}"

same 'stored rows' "$(query 'SELECT COUNT(*) FROM reports')" 2
same 'stored values' \
  "$(query "SELECT device, at, lat, lon, accuracy, battery, charging, steps FROM reports WHERE id = 'report-0001'")" \
  "a13|$now|40.4|-3.7|13|68|0|1200"
same 'position is null' "$(query "SELECT lat IS NULL AND lon IS NULL FROM reports WHERE id = 'report-0002'")" 1
same 'database is private' "$(stat -c %a "$db")" 600

# Reading
url="$read_url"
get() { expect "$1" "$2" -H "X-Ping-Token: $read_token" -G "${@:3}"; }
expect 'read: no token configured' 503
printf '%s' "$read_token" | sha256sum | cut -d' ' -f1 > "$site/ping-data/read-token.sha256"
expect 'read: no token' 401
expect 'read: the sending token cannot read' 401 -H "X-Ping-Token: $token"
expect 'read: POST' 405 -H "X-Ping-Token: $read_token" -d '{}'

get 'latest' 200
same 'latest: newest report and newest position' \
  "$(jq -c '[.latest[] | [.device, .report.battery, .report.lat, .position.lat, .report.charging, .position.charging]]' "$site/out")" \
  '[["a13",67,null,40.4,null,false]]'
same 'latest: server time' "$(jq '.now >= '"$now" "$site/out")" true

range=(-d device=a13 -d "from=$now" -d "to=$((now + 1))")
get 'history' 200 "${range[@]}"
same 'history: both reports' "$(jq -c '[.reports[].battery] | sort' "$site/out")" '[67,68]'
get 'history: end is exclusive' 200 -d device=a13 -d "from=$((now - 60))" -d "to=$now"
same 'history: empty' "$(jq -c .reports "$site/out")" '[]'
get 'history: unknown device' 200 -d device=other -d "from=$now" -d "to=$((now + 1))"
same 'history: nothing for another device' "$(jq -c .reports "$site/out")" '[]'
get 'history: bad device' 400 -d 'device=../x' -d "from=$now" -d "to=$((now + 1))"
get 'history: device as a list' 400 -d 'device[]=a13' -d "from=$now" -d "to=$((now + 1))"
get 'history: missing range' 400 -d device=a13
get 'history: bad range' 400 -d device=a13 -d from=5 -d to=5
get 'history: range too long' 400 -d device=a13 -d from=0 -d to=9999999

# Activity fields
active="{$base,\"id\":\"report-0003\",\"plugged\":true,\"moved\":false,\"unlocks\":2,\"screen_secs\":95,\"knock\":4100,\"knock_at\":$now,\"motion_secs\":240,\"motion_avg\":180,\"motion_peak\":2900,\"jolts\":0}"
url="$send_url"
post 'activity report' 200 "$active"
post 'bad moved' 400 "{$base,\"id\":\"report-0004\",\"moved\":1}"
post 'bad plugged' 400 "{$base,\"id\":\"report-0004\",\"plugged\":\"yes\"}"
post 'bad unlocks' 400 "{$base,\"id\":\"report-0004\",\"unlocks\":-1}"
post 'knock without its time' 400 "{$base,\"id\":\"report-0004\",\"knock\":4100}"
post 'movement incomplete' 400 "{$base,\"id\":\"report-0004\",\"motion_secs\":240,\"motion_peak\":2900}"
post 'bad jolts' 400 "{$base,\"id\":\"report-0004\",\"jolts\":-1}"
post 'bad version' 400 "{$base,\"id\":\"report-0004\",\"version\":0}"
post 'bad screen_secs' 400 "{$base,\"id\":\"report-0004\",\"screen_secs\":1.5}"
url="$read_url"
get 'activity in the history' 200 "${range[@]}"
same 'activity values' \
  "$(jq -c '.reports[] | select(.id == "report-0003") | [.plugged, .moved, .unlocks, .screen_secs, .knock, .knock_at - '"$now"', .motion_secs, .motion_avg, .motion_peak, .jolts]' "$site/out")" \
  '[true,false,2,95,4100,0,240,180,2900,0]'

get 'latest with a knock' 200
same 'latest: newest knock' "$(jq -c '.latest[0].knock | [.mg, .at - '"$now"']' "$site/out")" '[4100,0]'
query "UPDATE reports SET knock_at = $((now - 90000)) WHERE knock IS NOT NULL RETURNING 1" > /dev/null
get 'latest with an old knock' 200
same 'latest: no knock after a day' "$(jq -c '.latest[0].knock' "$site/out")" null

# Only knocks over what is usual for that phone: 100 shakes over [days], from 3 g up in steps of [step], and then knocks.
usual() {
  php -r '$d = new PDO("sqlite:" . $argv[1]); $d->exec("DELETE FROM reports WHERE device = \"usual\"");
    $q = $d->prepare("INSERT INTO reports (device, id, at, received_at, motion_peak, knock, knock_at) VALUES (\"usual\", ?, ?, 0, ?, ?, ?)");
    for ($i = 1; $i <= 100; $i++) $q->execute(["u$i", $argv[2] - $i % $argv[3] * 86400, 3000 + $i * $argv[4], null, null]);
    foreach (array_slice($argv, 5) as $n => $mg) $q->execute(["k$n", $argv[2] - 60 + $n, null, $mg, $argv[2] - 60 + $n]);' "$db" "$now" "$@"
  get "knocks: $*" 200
  jq -c '.latest[] | select(.device == "usual") | .knock.mg' "$site/out"
}
same 'knock: usual for this phone' "$(usual 6 5 3400)" null
same 'knock: over the usual' "$(usual 6 5 3500)" 3500
same 'knock: rough use, under the ceiling' "$(usual 6 50 3900)" null
same 'knock: rough use, over the ceiling' "$(usual 6 50 4000)" 4000
same 'knock: a usual one does not hide the one before' "$(usual 6 5 9000 3400)" 9000
same 'knock: too few days to know' "$(usual 3 5 3100)" 3100
usual 6 50 3900 3400 > /dev/null
same 'knock: all of them and the usual, for the app to choose' \
  "$(jq -c '.latest[] | select(.device == "usual") | [[.knocks[].mg], .usual_shake]' "$site/out")" '[[3400,3900],7750]'
query "DELETE FROM reports WHERE device = 'usual' RETURNING 1" > /dev/null

# Guest key: one phone only.
printf '{"key":"%s","device":"a13"}' "$(printf guest | sha256sum | cut -d' ' -f1)" > "$site/ping-data/guest.json"
guest() { expect "$1" "$2" -H 'X-Ping-Token: guest' -G "${@:3}"; }
query "INSERT INTO reports (device, id, at, received_at) VALUES ('other', 'guest-test', $now, $now) RETURNING 1" > /dev/null
query "INSERT INTO senders VALUES ('other', 'x', 'x', 'location', $now) RETURNING 1" > /dev/null
get 'reader: latest' 200
same 'reader: sees both' "$(jq -c '[[.latest[].device], [.setup[].device]]' "$site/out")" '[["a13","other"],["other"]]'
guest 'guest: latest' 200
same 'guest: sees its phone only' "$(jq -c '[[.latest[].device], [.setup[].device]]' "$site/out")" '[["a13"],[]]'
same 'guest: no trace of the other' "$(grep -c other "$site/out" || true)" 0
guest 'guest: history' 200 -d device=a13 -d "from=$((now - 60))" -d "to=$((now + 60))"
guest 'guest: history of another' 403 -d device=other -d "from=$((now - 60))" -d "to=$((now + 60))"
expect 'guest: wrong key' 401 -H 'X-Ping-Token: guess'
url="$send_url"
expect 'guest: cannot send' 401 -H 'X-Ping-Token: guest' -d "{$base,\"id\":\"guest-send\"}"
url="http://127.0.0.1:$port/ping/log.php"
guest 'guest: no log' 401 -d device=a13
url="$read_url"
: > "$site/ping-data/guest.json"
guest 'guest: cancelled' 401
get 'reader: still works' 200
query "DELETE FROM reports WHERE device = 'other' RETURNING 1" > /dev/null
query "DELETE FROM senders WHERE device = 'other' RETURNING 1" > /dev/null

# Invitations: one code, one phone, one key
claim_url="http://127.0.0.1:$port/ping/claim.php"
setup_url="http://127.0.0.1:$port/ping/setup.php"
code=0123456789abcdef0123456789abcdef
key="$(printf 'a%.0s' $(seq 64))"
other_key="$(printf 'b%.0s' $(seq 64))"
invite() { printf '{"code":"%s","device":"%s","expires":%s}' "$(printf '%s' "$1" | sha256sum | cut -d' ' -f1)" "$2" "$3" > "$site/ping-data/invite.json"; }
claim() { expect "$1" "$2" -H "X-Ping-Token: $3" -d "{\"code\":\"$4\"}"; }
url="$claim_url"
expect 'claim: GET' 405
claim 'claim: no invitation' 403 "$key" "$code"
invite "$code" phone2 $((now - 1))
claim 'claim: expired' 410 "$key" "$code"
invite "$code" phone2 $((now + 600))
claim 'claim: wrong code' 403 "$key" "${code/0/f}"
claim 'claim: malformed code' 400 "$key" nope
claim 'claim: weak key' 400 short "$code"
same 'claim: nothing stored by refusals' "$(query 'SELECT COUNT(*) FROM senders')" 0
claim 'claim' 200 "$key" "$code"
same 'claim: says the device' "$(jq -r .device "$site/out")" phone2
claim 'claim: same phone again' 200 "$key" "$code"
claim 'claim: another phone' 409 "$other_key" "$code"
invite "$code" phone2 $((now - 1))
claim 'claim: same phone after it expired' 200 "$key" "$code"
same 'claim: key not stored readable' "$(query "SELECT COUNT(*) FROM senders WHERE key_hash = '$key'")" 0

url="$setup_url"
step() { expect "$1" "$2" -H "X-Ping-Token: $3" -d "{\"step\":\"$4\"}"; }
step 'setup: no such key' 401 "$other_key" battery
step 'setup: shared token' 400 "$token" battery
step 'setup: unknown step' 400 "$key" lunch
step 'setup' 200 "$key" battery
url="$read_url"
expect 'phone key cannot read' 401 -H "X-Ping-Token: $key"
get 'setup in the latest' 200
same 'setup: shown before any report' "$(jq -c '[.setup[] | [.device, .step]]' "$site/out")" '[["phone2","battery"]]'

url="$send_url"
own() { expect "$1" "$2" -H "X-Ping-Token: $3" -d "{\"device\":\"$4\",\"id\":\"report-own1\",\"at\":$now,\"version\":2}"; }
own 'own key: another device' 401 "$key" a13
own 'own key' 200 "$key" phone2
: > "$site/ping-data/token.sha256"
own 'own key without a shared token' 200 "$key" phone2
own 'empty shared token lets nobody in' 401 '' phone2
own 'old shared token' 401 "$token" phone2
printf '%s' "$token" | sha256sum | cut -d' ' -f1 > "$site/ping-data/token.sha256"
url="$read_url"
get 'setup is over' 200
same 'setup: gone, version kept' \
  "$(jq -c '[.setup, (.latest[] | select(.device == "phone2") | .report.version)]' "$site/out")" '[[],2]'

log_url="http://127.0.0.1:$port/ping/log.php"
url="$log_url"
log() { expect "$1" "$2" -H "X-Ping-Token: $3" -d "{\"device\":\"$4\",\"lines\":$5}"; }
lines="[{\"at\":$now,\"text\":\"app started\"},{\"at\":$now,\"text\":\"network: lost\"}]"
log 'log: no such key' 401 "$other_key" phone2 "$lines"
log 'log: another device' 401 "$key" a13 "$lines"
log 'log: not lines' 400 "$key" phone2 '{"at":1}'
log 'log: bad line' 400 "$key" phone2 '[{"at":"x","text":"y"}]'
log 'log' 200 "$key" phone2 "$lines"
log 'log: repeated' 200 "$key" phone2 "$lines"
log 'log: shared token' 200 "$token" a13 "$lines"
log 'log: too old' 200 "$key" phone2 '[{"at":1000,"text":"old"}]'
log 'log: over the size of a report' 200 "$key" phone2 "[$(for i in 1 2 3; do printf '{"at":%s,"text":"%s"},' "$((now - i))" "$(head -c 3900 /dev/zero | tr '\0' x)"; done | sed 's/,$//')]"
expect 'log: a phone key cannot read' 401 -H "X-Ping-Token: $key" -G -d device=phone2
get 'log: read' 200 -d device=phone2
same 'log: once, in order, without the old one' "$(jq -c '[.lines[] | .text | select(length < 100)]' "$site/out")" '["app started","network: lost"]'
get 'log: bad device' 400 -d device=../x

url="$claim_url"
new_code=fedcba9876543210fedcba9876543210
invite "$new_code" phone2 $((now + 600))
claim 'claim: new invitation' 200 "$other_key" "$new_code"
url="$send_url"
own 'replaced key' 401 "$key" phone2
own 'new key' 200 "$other_key" phone2
query "DELETE FROM reports WHERE device = 'phone2' RETURNING 1" > /dev/null
url="$read_url"

# Deletion after 7 days, by reading (the daily call) and by sending
week=$((7 * 86400))
old() { query "INSERT INTO reports (device, id, at, received_at, lat, lon) VALUES ('$1', 'old-$2', $3, $3, 1, 2) RETURNING 1" > /dev/null; }
old gone 1 $((now - week - 60))
query "INSERT INTO log (device, at, text) VALUES ('gone', $((now - week - 60)), 'x') RETURNING 1" > /dev/null
old a13 2 $((now - week + 600))
get 'reading deletes' 200
same 'reading: old log deleted too' "$(query "SELECT COUNT(*) FROM log WHERE device = 'gone'")" 0
same 'reading: a silent phone is deleted too' "$(jq -c '[.latest[].device]' "$site/out")" '["a13"]'
same 'reading: only the old one' "$(query "SELECT group_concat(id) FROM reports WHERE id LIKE 'old-%'")" old-2
old gone 3 $((now - week - 60))
url="$send_url"
post 'sending deletes' 200 "{$base,\"id\":\"report-0005\"}"
same 'sending: only the old one' "$(query "SELECT group_concat(id) FROM reports WHERE id LIKE 'old-%'")" old-2

# A database made by the first version, without the activity columns
upgrade() {
  rm "$db"
  php -r '$d = new PDO("sqlite:" . $argv[1]); $d->exec("CREATE TABLE reports (device TEXT NOT NULL, id TEXT NOT NULL,
    at INTEGER NOT NULL, received_at INTEGER NOT NULL, lat REAL, lon REAL, accuracy REAL, battery INTEGER,
    charging INTEGER, steps INTEGER, PRIMARY KEY (device, id))");
    $d->exec("INSERT INTO reports (device, id, at, received_at, battery) VALUES (\"a13\", \"first-01\", $argv[2], $argv[2], 44)");' "$db" "$now"
}
upgrade
post 'upgrade by sending' 200 "$active"
same 'upgrade: both rows' "$(query 'SELECT COUNT(*), SUM(unlocks), MIN(battery) FROM reports')" '2|2|44'
upgrade
url="$read_url"
get 'upgrade by reading' 200
same 'upgrade: old row reads back' "$(jq -c '.latest[0].report | [.battery, .moved]' "$site/out")" '[44,null]'

rm "$db"
get 'latest without a database' 200
same 'latest without a database: empty' "$(jq -c '[.latest, .setup]' "$site/out")" '[[],[]]'
url="http://127.0.0.1:$port/ping/common.php"
expect 'common.php does nothing by itself' 200
same 'common.php prints nothing' "$(cat "$site/out")" ''

echo "ok: $passed checks"
