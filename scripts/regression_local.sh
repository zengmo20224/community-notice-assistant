#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
(cd law_front && npm ci && npm test && npm run build)
node --test miniprogram/tests/*.test.js
mvn -B -ntp -f yudao/pom.xml -pl yudao-server -am verify
