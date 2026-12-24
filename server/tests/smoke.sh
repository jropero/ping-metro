#!/usr/bin/env bash
# Runs ping.php and reports.php under PHP's built-in server, in a copy of the live folder layout.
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
active="{$base,\"id\":\"report-0003\",\"plugged\":true,\"moved\":false,\"unlocks\":2,\"screen_secs\":95}"
url="$send_url"
post 'activity report' 200 "$active"
post 'bad moved' 400 "{$base,\"id\":\"report-0004\",\"moved\":1}"
post 'bad plugged' 400 "{$base,\"id\":\"report-0004\",\"plugged\":\"yes\"}"
post 'bad unlocks' 400 "{$base,\"id\":\"report-0004\",\"unlocks\":-1}"
post 'bad screen_secs' 400 "{$base,\"id\":\"report-0004\",\"screen_secs\":1.5}"
url="$read_url"
get 'activity in the history' 200 "${range[@]}"
same 'activity values' \
  "$(jq -c '.reports[] | select(.id == "report-0003") | [.plugged, .moved, .unlocks, .screen_secs]' "$site/out")" \
  '[true,false,2,95]'

# Deletion after 7 days, by reading (the daily call) and by sending
week=$((7 * 86400))
old() { query "INSERT INTO reports (device, id, at, received_at, lat, lon) VALUES ('$1', 'old-$2', $3, $3, 1, 2) RETURNING 1" > /dev/null; }
old gone 1 $((now - week - 60))
old a13 2 $((now - week + 600))
get 'reading deletes' 200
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
same 'latest without a database: empty' "$(jq -c .latest "$site/out")" '[]'
url="http://127.0.0.1:$port/ping/common.php"
expect 'common.php does nothing by itself' 200
same 'common.php prints nothing' "$(cat "$site/out")" ''

echo "ok: $passed checks"
