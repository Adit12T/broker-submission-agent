#!/usr/bin/env bash
# Starts PostgreSQL, Temporal and Keycloak without Docker. For machines that have the binaries but no Docker.
# Set PG_BIN, TEMPORAL_BIN and KEYCLOAK_HOME. Data goes to .work/ and is deleted at each start.
set -euo pipefail
cd "$(dirname "$0")/.."
: "${PG_BIN:?}" "${TEMPORAL_BIN:?}" "${KEYCLOAK_HOME:?}"
set -a; . ./.env; set +a
W="$PWD/.work"; mkdir -p "$W"; rm -rf "$W/pg" "$W/temporal.db" "$KEYCLOAK_HOME/data/h2" "$KEYCLOAK_HOME/data/import"
as_pg() { if [ "$(id -u)" = 0 ]; then runuser -u postgres -- "$@"; else "$@"; fi; }
mkdir "$W/pg"; [ "$(id -u)" = 0 ] && chown postgres "$W/pg" && chmod o+x "$W" "$PWD" "$(dirname "$PWD")"
(umask 077; echo "$DB_PASSWORD" > "$W/pw"); [ "$(id -u)" = 0 ] && chown postgres "$W/pw"
as_pg "$PG_BIN/initdb" -D "$W/pg" -A scram-sha-256 --pwfile="$W/pw" -U submissions >/dev/null; rm -f "$W/pw"
as_pg "$PG_BIN/pg_ctl" -D "$W/pg" -o "-p 5432 -k /tmp" -l "$W/pg/log" -w start >/dev/null
PGPASSWORD="$DB_PASSWORD" "$PG_BIN/createdb" -h localhost -U submissions submissions
nohup "$TEMPORAL_BIN" server start-dev --db-filename "$W/temporal.db" --log-level error >"$W/temporal.log" 2>&1 &
mkdir -p "$KEYCLOAK_HOME/data/import"; cp "deploy/realm.json" "$KEYCLOAK_HOME/data/import/realm.json"
KC_BOOTSTRAP_ADMIN_USERNAME=admin KC_BOOTSTRAP_ADMIN_PASSWORD="$KEYCLOAK_ADMIN_PASSWORD" \
  nohup "$KEYCLOAK_HOME/bin/kc.sh" start-dev --http-port 8180 --import-realm >"$W/keycloak.log" 2>&1 &
for _ in $(seq 90); do curl -sf http://localhost:8180/realms/submissions >/dev/null && { echo "ready"; exit 0; }; sleep 2; done
echo "Keycloak did not start; see .work/keycloak.log"; exit 1
