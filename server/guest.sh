#!/usr/bin/env bash
# Makes a reading key that shows one phone only, for somebody else's viewer.
#   bash server/guest.sh <device>
#   bash server/guest.sh --cancel
# Deploys to the live server. There is one guest key: a new one cancels the previous one.
# The key is shown once, here. Run it in a private terminal.
set -euo pipefail

device="${1:-}"
here="$(dirname "$0")"
if [ "$device" = --cancel ]; then
  gh secret delete PING_GUEST
  bash "$here/deploy.sh"
  echo "The guest key no longer works"
  exit
fi
if ! [[ "$device" =~ ^[a-z0-9-]{1,32}$ ]] || [[ "$device" = -* ]]; then
  sed -n '2,6s/^# \{0,1\}//p' "$0" >&2
  exit 1
fi

key="$(openssl rand -hex 16)"
jq -nc --arg key "$(printf '%s' "$key" | sha256sum | cut -d' ' -f1)" --arg device "$device" '{$key, $device}' |
  gh secret set PING_GUEST
bash "$here/deploy.sh"

# On stdin, so it is not in the list of running programs. Only names are looked at.
seen="$(printf 'X-Ping-Token: %s' "$key" | curl -sS -m 30 --retry 3 --fail -H @- https://ekult.co.uk/ping/reports.php |
  jq -r '[.latest[].device, .setup[].device] | unique | join(" ")')"
if [ -n "$seen" ] && [ "$seen" != "$device" ]; then
  echo "This key shows other phones too, do not share it: $seen" >&2
  exit 1
fi
echo "Checked: it shows ${seen:-nothing yet ($device has not sent anything)}"
echo "Key that only shows $device:"
echo "$key"
