#!/usr/bin/env bash
# Prints the log a phone sent in the last 7 days. Asks for PING_READ_TOKEN; shows no positions.
#   bash server/log.sh <device>
set -euo pipefail
device="${1:-}"
[[ "$device" =~ ^[a-z0-9-]{1,32}$ ]] || { sed -n '2,3s/^# \{0,1\}//p' "$0" >&2; exit 1; }
read -rsp 'Reading key: ' token
echo >&2
# On stdin, so it is not in the list of running programs.
answer="$(printf 'X-Ping-Token: %s' "$token" | curl -sS -m 30 --fail -H @- "https://ekult.co.uk/ping/log.php?device=$device")"
jq -r '.lines[] | "\(.at | strflocaltime("%d/%m %H:%M:%S"))  \(.text)"' <<< "$answer"
