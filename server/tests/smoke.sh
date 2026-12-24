#!/usr/bin/env bash
# Runs ping.php under PHP's built-in server, in a copy of the live folder layout.
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
port="${PORT:-8098}"
url="http://127.0.0.1:$port/ping/ping.php"
token=smoke-test-token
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

echo "ok: $passed checks"
