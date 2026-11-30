#!/usr/bin/env bash
set -euo pipefail
base="http://127.0.0.1:${COMMUNITY_PORT:-8765}"
curl --fail --silent --show-error "$base/api/health"
curl --fail --silent --show-error "$base/api/notices" >/dev/null
curl --fail --silent --show-error "$base/" >/dev/null
echo "Community API and Vue entry returned successfully."
