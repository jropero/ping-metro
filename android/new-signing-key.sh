#!/usr/bin/env bash
# Makes the key that signs the app. Run once, then back up both files: without them her phone
# cannot be updated, only reinstalled from nothing.
set -euo pipefail
cd "$(dirname "$0")"
dir="$HOME/.config/ping-metro"
key="$dir/ping-release.jks"
if [ -e "$key" ] || [ -e keystore.properties ]; then
  echo "There is a key already ($key or $PWD/keystore.properties)" >&2
  exit 1
fi
umask 077
mkdir -p "$dir"
PING_KEY_PASSWORD="$(openssl rand -hex 24)"
export PING_KEY_PASSWORD
keytool -genkeypair -keystore "$key" -alias ping -keyalg RSA -keysize 4096 -validity 18250 \
  -dname CN=Ping -storepass:env PING_KEY_PASSWORD -keypass:env PING_KEY_PASSWORD
printf 'file=%s\npassword=%s\n' "$key" "$PING_KEY_PASSWORD" > keystore.properties
echo "Done. Back up these two files, together and in private:"
echo "  $key"
echo "  $PWD/keystore.properties"
