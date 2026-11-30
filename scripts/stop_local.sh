#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
pidfile="$root/.run/yudao.pid"
[[ -s "$pidfile" ]] || exit 0
pid="$(cat "$pidfile")"
[[ "$pid" =~ ^[0-9]+$ ]] || exit 1
if ! kill -0 "$pid" 2>/dev/null; then exit 0; fi
if tr '\0' '\n' <"/proc/$pid/cmdline" | grep -Fxq "$root/yudao/yudao-server/target/yudao-server.jar"; then
  kill "$pid"
else
  echo "The recorded process does not belong to this project"; exit 1
fi
