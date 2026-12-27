#!/usr/bin/env bash
# Makes a one-time link that installs Ping on a phone and gives it its own sending key.
#   bash server/invite.sh <device> <name shown on the phone> [--viewer]
# --viewer: that phone may also look at the others (it still needs PING_READ_TOKEN, typed by hand).
# Deploys to the live server. A new link cancels the previous one; when it is used, that device's
# old key stops working.
set -euo pipefail

device="${1:-}"
name="${2:-}"
if ! [[ "$device" =~ ^[a-z0-9-]{1,32}$ ]] || [ -z "$name" ]; then
  sed -n '2,6s/^# \{0,1\}//p' "$0" >&2
  exit 1
fi
viewer=
[ "${3:-}" != --viewer ] || viewer='&v=1'

code="$(openssl rand -hex 16)"
expires=$(($(date +%s) + 7 * 86400))
jq -nc --arg code "$(printf '%s' "$code" | sha256sum | cut -d' ' -f1)" --arg device "$device" \
  --argjson expires "$expires" '{$code, $device, $expires}' | gh secret set PING_INVITE

bash "$(dirname "$0")/deploy.sh"

echo "Valid until $(date -d "@$expires" '+%d/%m %H:%M'), for one phone:"
echo "https://ekult.co.uk/ping/instalar.html#c=$code&n=$(jq -rn --arg n "$name" '$n | @uri')$viewer"
