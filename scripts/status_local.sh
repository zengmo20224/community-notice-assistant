#!/usr/bin/env bash
set -euo pipefail
curl -fsS --max-time 5 "http://127.0.0.1:${COMMUNITY_PORT:-8765}/api/health"
echo
