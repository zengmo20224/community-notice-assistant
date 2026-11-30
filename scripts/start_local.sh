#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
cd "$root"
jar="$root/yudao/yudao-server/target/yudao-server.jar"
pidfile="$root/.run/yudao.pid"
: "${COMMUNITY_DB_URL:?Set COMMUNITY_DB_URL}"
: "${COMMUNITY_DB_USER:?Set COMMUNITY_DB_USER}"
: "${COMMUNITY_DB_PASSWORD:?Set COMMUNITY_DB_PASSWORD}"
mkdir -p .run
if [[ -s "$pidfile" ]] && kill -0 "$(cat "$pidfile")" 2>/dev/null; then
  echo "A recorded process is running; check scripts/status_local.sh"; exit 1
fi
if [[ ! -f "$jar" ]]; then
  (cd law_front && npm ci && npm run build)
  mvn -B -ntp -f yudao/pom.xml -pl yudao-server -am verify
fi
cd server-spring
nohup java -Dfile.encoding=UTF-8 -jar "$jar" >"$root/.run/yudao.log" 2>&1 &
echo "$!" >"$pidfile"
echo "Read .run/yudao.log and use scripts/status_local.sh to check readiness."
