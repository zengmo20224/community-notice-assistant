#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/../law_front"

if [[ ! -x node_modules/.bin/vite || "${FORCE_NPM_INSTALL:-false}" == "true" ]]; then
  npm ci
fi

export VITE_PROXY_TARGET="${VITE_PROXY_TARGET:-${BACKEND_URL:-http://127.0.0.1:${COMMUNITY_PORT:-8765}}}"
host="${HOST:-${FRONTEND_HOST:-127.0.0.1}}"
port="${PORT:-${FRONTEND_PORT:-13000}}"

exec npm run serve -- --host "$host" --port "$port"
