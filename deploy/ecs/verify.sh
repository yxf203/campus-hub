#!/usr/bin/env bash
# PostgreSQL is an ephemeral GitHub Actions service, never the ECS database.
set -euo pipefail
[[ ${GITHUB_ACTIONS:-} == true && ${PGPASSWORD:-} == ci-ephemeral-only ]]
export DB_URL='jdbc:postgresql://127.0.0.1:5432/campus'
psql -X -h 127.0.0.1 -U campus_admin -d postgres -v ON_ERROR_STOP=1 <<'SQL'
\getenv migrator DB_MIGRATION_PASSWORD
\getenv identity DB_PASSWORD
\getenv m1 M1_DB_PASSWORD
\getenv m3 M3_DB_PASSWORD
CREATE ROLE campus_migrator LOGIN PASSWORD :'migrator';
CREATE ROLE campus_identity LOGIN PASSWORD :'identity';
CREATE ROLE campus_m1 LOGIN PASSWORD :'m1';
CREATE ROLE campus_m3 LOGIN PASSWORD :'m3';
CREATE DATABASE campus OWNER campus_migrator;
REVOKE ALL ON DATABASE campus FROM PUBLIC;
GRANT CONNECT ON DATABASE campus TO campus_identity,campus_m1,campus_m3;
SQL
export PGPASSWORD="$DB_MIGRATION_PASSWORD"
python3 -B - "$GITHUB_SHA" <<'PY'
from pathlib import Path
import sys
sys.path.insert(0, 'deploy/ecs')
from receive import extract
extract(Path("campus.zip"), Path("bundle"), sys.argv[1])
PY
cd bundle
db=(psql -X -qAt -v ON_ERROR_STOP=1 -h 127.0.0.1 -U campus_migrator -d campus)
java -Xmx256m -cp '.:lib/*' Migrate
"${db[@]}" -1 -f grant.sql
before=$("${db[@]}" -c "SELECT count(*) FROM flyway_schema_history WHERE success")
[[ "$before" -eq $(find sql -name 'V*.sql' | wc -l) ]]
DB_USER=campus_migrator DB_PASSWORD="$DB_MIGRATION_PASSWORD" java -Xmx256m -jar m2.jar \
  --spring.profiles.active=dev,seed --spring.main.web-application-type=none
java -Xmx256m -cp '.:lib/*' Migrate | tee second.log
grep -F 'Applied 0, schema' second.log
[[ $("${db[@]}" -c "SELECT count(*) FROM iam_user WHERE username='member' AND enabled") == 1 ]]
[[ $("${db[@]}" -c "SELECT count(*) FROM flyway_schema_history") == "$before" ]]
