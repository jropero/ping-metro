#!/usr/bin/env bash
# Deploys main to the live server and waits until it is done. Used by invite.sh and guest.sh.
set -euo pipefail

last="$(gh run list -w deploy.yml -L 1 --json databaseId -q '.[0].databaseId // 0')"
gh workflow run deploy.yml
run="$last"
for _ in $(seq 1 30); do
  run="$(gh run list -w deploy.yml -L 1 --json databaseId -q '.[0].databaseId // 0')"
  [ "$run" = "$last" ] || break
  sleep 2
done
[ "$run" != "$last" ] || { echo "The deploy did not start" >&2; exit 1; }
# The server's SSH port sometimes does not answer: try again.
for try in 1 2 3; do
  ! gh run watch "$run" --exit-status > /dev/null 2>&1 || break
  [ "$try" != 3 ] || { echo "The deploy failed: gh run view $run" >&2; exit 1; }
  echo "The deploy failed, trying again" >&2
  gh run rerun "$run" --failed
  sleep 5
done
