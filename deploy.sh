#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
: "${COMMUNITY_DB_URL:?Set the JDBC URL for the project MySQL 8 database}"
: "${COMMUNITY_DB_USER:?Set the project database user}"
: "${COMMUNITY_DB_PASSWORD:?Set the database password}"
(cd law_front && npm ci && npm run build)
mvn -B -ntp -f yudao/pom.xml -pl yudao-server -am verify
cd server-spring
exec java -Dfile.encoding=UTF-8 -jar ../yudao/yudao-server/target/yudao-server.jar
