#!/usr/bin/env bash
# The whole lake locally, nothing leaves this machine: a throwaway Postgres with the four service
# databases migrated and seeded as on dev, the exporter on its read-only login, then verify, a
# change, a second export and verify again. The lake is kept in services/lake-exporter/.lake-local
# afterwards for queries (see the README). KEEP=1 also keeps Postgres running.
set -euo pipefail

ROOT=$(cd "$(dirname "$0")/../../.." && pwd)
SERVICE="$ROOT/services/lake-exporter"
NET=crm-lake-local
PG=crm-lake-pg
ADMIN_PASSWORD=local-only-$RANDOM$RANDOM
STATE=$(mktemp -d)
LAKE="$SERVICE/.lake-local"
TOKEN_KEY=$(openssl rand -hex 24)

cleanup() {
  rm -rf "$STATE"
  if [ "${KEEP:-}" != 1 ]; then
    docker rm -f "$PG" >/dev/null 2>&1 || true
    docker network rm "$NET" >/dev/null 2>&1 || true
  fi
}
trap cleanup EXIT

step() { printf '\n== %s\n' "$1"; }

step "Postgres 17 and the exporter image"
docker rm -f "$PG" >/dev/null 2>&1 || true
docker network inspect "$NET" >/dev/null 2>&1 || docker network create "$NET" >/dev/null
docker run -d --name "$PG" --network "$NET" -e POSTGRES_PASSWORD="$ADMIN_PASSWORD" postgres:17 >/dev/null
docker build -q -t crm-lake-exporter:local "$SERVICE" >/dev/null
docker build -q -t crm-lake-local:local -f "$SERVICE/local/Dockerfile" "$SERVICE/local" >/dev/null
until docker exec "$PG" pg_isready -U postgres -q; do sleep 1; done
sleep 2

admin() {
  docker run --rm --network "$NET" -v "$ROOT":/repo:ro -v "$STATE":/state \
    -e DB_HOST="$PG" -e ADMIN_USERNAME=postgres -e ADMIN_PASSWORD="$ADMIN_PASSWORD" -e DB_SSLMODE=disable \
    crm-lake-local:local python /repo/services/lake-exporter/local/prepare.py "$1"
}
lake() {
  local user password
  user=$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["username"])' "$STATE/reader.json")
  password=$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["password"])' "$STATE/reader.json")
  docker run --rm --network "$NET" --user 0 -v "$LAKE":/lake \
    -e LAKE_DIR=/lake -e LAKE_TOKEN_KEY="$TOKEN_KEY" -e LAKE_FULL_REFRESH_HOURS="${FULL_REFRESH_HOURS:-24}" \
    -e LAKE_DB_HOST="$PG" -e LAKE_DB_USER="$user" -e LAKE_DB_PASSWORD="$password" -e LAKE_DB_SSLMODE=disable \
    -e VERIFY_DB_HOST="$PG" -e VERIFY_DB_USER=postgres -e VERIFY_DB_PASSWORD="$ADMIN_PASSWORD" -e VERIFY_DB_SSLMODE=disable \
    crm-lake-exporter:local "$@"
}

step "Service databases and logins"
admin provision

step "Migrations, as the dev migration task runs them"
for service in user-management client-management client-request-case-management engagement-outreach; do
  database=${service//-/_}
  schema=$([ "$service" = client-request-case-management ] && echo client_request || echo "$database")
  # Redgate publishes the Flyway image for amd64 only; Docker emulates it on Apple silicon.
  docker build -q --platform linux/amd64 -f "$ROOT/scripts/db/migration.Dockerfile" --build-arg SERVICE="$service" -t "crm-migration:$service" "$ROOT" >/dev/null
  user=$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))[sys.argv[2]]["username"])' "$STATE/migrators.json" "$database")
  password=$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))[sys.argv[2]]["password"])' "$STATE/migrators.json" "$database")
  docker run --rm --platform linux/amd64 --network "$NET" -e FLYWAY_URL="jdbc:postgresql://$PG:5432/$database" -e FLYWAY_USER="$user" \
    -e FLYWAY_PASSWORD="$password" -e FLYWAY_DEFAULT_SCHEMA="$schema" -e FLYWAY_SCHEMAS="$schema" \
    -e FLYWAY_IGNORE_MIGRATION_PATTERNS='*:pending' "crm-migration:$service" -q migrate
  echo "migrated $database"
done

step "Demo data and the exporter's read-only login"
admin seed

step "The exporter's login cannot read names or message text"
reader_password=$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["password"])' "$STATE/reader.json")
for probe in "client_management:SELECT first_name FROM client_management.client LIMIT 1" \
             "client_request_case_management:SELECT body_text FROM client_request.case_message LIMIT 1" \
             "client_request_case_management:SELECT draft_text FROM client_request.reply_draft_use LIMIT 1" \
             "client_request_case_management:SELECT extraction_json FROM client_request.attachment_reading LIMIT 1" \
             "engagement_outreach:SELECT notes FROM engagement_outreach.contact_attempt LIMIT 1" \
             "client_request_case_management:INSERT INTO client_request.case_flag VALUES (gen_random_uuid(), gen_random_uuid(), 'x', now())"; do
  if docker exec -e PGPASSWORD="$reader_password" "$PG" psql -h localhost -U crm_lake_reader -d "${probe%%:*}" -qAt -c "${probe#*:}" >/dev/null 2>&1; then
    echo "ALLOWED, which it must not be: ${probe#*:}"; exit 1
  fi
  echo "refused: ${probe#*:}"
done

# Emptied rather than recreated: Docker Desktop can keep a stale mount of a folder deleted moments before.
mkdir -p "$LAKE" && find "$LAKE" -mindepth 1 -delete
step "Export"
lake export
step "Verify: the same questions asked of the databases and the lake"
lake verify

step "Export again with nothing changed: the big tables read only changed rows, and none have"
lake export

step "A new transaction, a rejected case and a Draft reply use, then export (changed rows only) and verify"
admin change
lake export
lake verify

step "The daily full read, forced: every table read whole, then verify again"
FULL_REFRESH_HOURS=0 lake export
lake verify

step "Ask the lake"
lake query "SELECT c.category, count(*) AS cases, count(*) FILTER (WHERE c.status IN ('COMPLETED','REJECTED')) AS closed, \
round(avg(date_diff('hour', c.created_at, e.last)) / 24, 1) AS avg_days_to_last_update \
FROM cases c JOIN (SELECT \"case\", max(occurred_at) AS last FROM case_events GROUP BY 1) e ON e.\"case\" = c.\"case\" \
GROUP BY 1 ORDER BY 1"
lake query "SELECT table_name, count(*) AS runs, count(*) FILTER (WHERE changed) AS written, count(*) FILTER (WHERE full_read) AS read_whole FROM export_runs GROUP BY 1 ORDER BY 1"
