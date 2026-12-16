#!/usr/bin/env bash
# One fresh PostgreSQL service per job. Refuse existing roles/databases.
set -euo pipefail
: "${PGPASSWORD:?}" "${DB_MIGRATION_PASSWORD:?}" "${DB_PASSWORD:?}" "${M1_DB_PASSWORD:?}"
case "${1:-}" in
  database) databases=(campus) ;;
  m1|identity) databases=(campus_test) ;;
  m2) databases=(campus_test campus_m2_risk_test) ;;
  campus|approval) databases=(campus_e2e) ;;
  notifications) databases=(campus_notification_test) ;;
  *) echo 'Expected database, m1, identity, m2, campus, approval or notifications' >&2; exit 2 ;;
esac
export PGPORT="${PGPORT:-5432}"
admin=(psql -X -h 127.0.0.1 -U campus_admin -d postgres -v ON_ERROR_STOP=1)
"${admin[@]}" <<'SQL'
\getenv migrator DB_MIGRATION_PASSWORD
\getenv identity DB_PASSWORD
\getenv reservation M1_DB_PASSWORD
CREATE ROLE campus_migrator LOGIN PASSWORD :'migrator';
CREATE ROLE campus_identity LOGIN PASSWORD :'identity';
CREATE ROLE campus_m1 LOGIN PASSWORD :'reservation';
SQL

if [[ $1 == notifications ]]; then
  "${admin[@]}" <<'SQL'
\getenv maintenance M3_DB_PASSWORD
CREATE ROLE campus_m3 LOGIN PASSWORD :'maintenance';
SQL
fi

for db in "${databases[@]}"; do
  "${admin[@]}" -v db="$db" <<'SQL'
CREATE DATABASE :"db" OWNER campus_migrator;
REVOKE ALL ON DATABASE :"db" FROM PUBLIC;
GRANT CONNECT ON DATABASE :"db" TO campus_identity;
SQL
  if [[ $db != campus_m2_risk_test ]]; then
    "${admin[@]}" -c "GRANT CONNECT ON DATABASE $db TO campus_m1"
  fi
  export DB_URL="jdbc:postgresql://127.0.0.1:$PGPORT/$db"
  mvn -B -ntp -f backend/pom.xml -N -Pmigrate flyway:migrate flyway:validate
  if [[ $db == campus_notification_test ]]; then
    "${admin[@]}" -c "GRANT CONNECT ON DATABASE $db TO campus_m3"
    PGPASSWORD="$DB_MIGRATION_PASSWORD" psql -X -h 127.0.0.1 -U campus_migrator \
      -d "$db" -v ON_ERROR_STOP=1 -f scripts/m3/grant-application.sql
  fi
  if [[ $1 != database && $1 != m1 && $db != campus_m2_risk_test ]]; then
    DB_USER="$DB_MIGRATION_USER" DB_PASSWORD="$DB_MIGRATION_PASSWORD" \
      java -jar backend/m2-approval/target/m2-approval-0.1.0.jar \
      --spring.profiles.active=dev,seed --spring.main.web-application-type=none
  fi
done
