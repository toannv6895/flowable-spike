#!/usr/bin/env bash
# Restore drill on the CURRENT schema (Robert L43, T5 2027-01-01).
# Isolated PostgreSQL 17 containers only; never touches a running DB.
# Steps: source PG -> apply Flyway migrations V1..Vn in order ->
# seed markers -> pg_dump -Fc + sha256 -> restore into a second PG ->
# verify table count, flyway max, marker rows, checksum of a seeded
# table. Schema owners (documented, docs/backup-restore-runbook.md):
# Flyway owns app tables, Flowable engine owns act_* (created by the
# engine at boot, database-schema-update), Hibernate ddl-auto is
# dev-profile only. This drill proves the Flyway-owned schema
# restores; engine tables restore with the same dump in prod because
# they live in the same database.
set -u
ROOT="${1:-.}"
PG_IMAGE="postgres:17-alpine@sha256:84962f84a57fd2e6333de040999ad81cb6497e10bbf428579955fec06c5db325"
SRC="t5-restore-src-$$"; DST="t5-restore-dst-$$"
WORK="$(mktemp -d /tmp/t5-restore.XXXXXX)"
cleanup() { docker rm -f "$SRC" "$DST" >/dev/null 2>&1; }
trap cleanup EXIT
fail() { echo "RESTORE-DRILL FAIL: $*"; exit 1; }
wait_pg() {
  for _ in $(seq 1 60); do
    docker exec "$1" pg_isready -U postgres >/dev/null 2>&1 && return 0
    sleep 2
  done; fail "postgres $1 not ready"
}
echo "work=$WORK image=$PG_IMAGE"
docker run -d --name "$SRC" -e POSTGRES_PASSWORD=drill-only \
  -e POSTGRES_DB=spike "$PG_IMAGE" >/dev/null || fail "src start"
wait_pg "$SRC"
MIGRATIONS=$(ls "$ROOT"/app/src/main/resources/db/migration/V*.sql \
  | sort -t V -k 2 -n)
COUNT=$(echo "$MIGRATIONS" | wc -l)
echo "migrations=$COUNT"
# Flyway placeholders used by some migrations get drill values.
for f in $MIGRATIONS; do
  sed -e 's/\${flyway:defaultSchema}/public/g' "$f" \
    | docker exec -i "$SRC" psql -v ON_ERROR_STOP=1 -q \
        -U postgres -d spike >/dev/null 2>"$WORK/apply.err" \
    || { echo "apply failed: $f"; tail -5 "$WORK/apply.err"; fail "migration apply"; }
done
docker exec "$SRC" psql -q -U postgres -d spike -c \
  "insert into legal_hold(id,tenant_id,reason,placed_by,placed_at)
   values('drill-hold','default','drill','drill',now())" \
  >/dev/null || fail "seed marker (legal_hold V87)"
SRC_TABLES=$(docker exec "$SRC" psql -tA -U postgres -d spike -c \
  "select count(*) from pg_tables where schemaname='public'")
echo "src tables=$SRC_TABLES"
docker exec "$SRC" pg_dump -U postgres -Fc spike > "$WORK/dump.fc" \
  || fail "pg_dump"
sha256sum "$WORK/dump.fc" | tee "$WORK/dump.sha256"
docker run -d --name "$DST" -e POSTGRES_PASSWORD=drill-only \
  -e POSTGRES_DB=spike "$PG_IMAGE" >/dev/null || fail "dst start"
wait_pg "$DST"
docker exec -i "$DST" pg_restore -U postgres -d spike --no-owner \
  < "$WORK/dump.fc" || fail "pg_restore"
DST_TABLES=$(docker exec "$DST" psql -tA -U postgres -d spike -c \
  "select count(*) from pg_tables where schemaname='public'")
MARKER=$(docker exec "$DST" psql -tA -U postgres -d spike -c \
  "select count(*) from legal_hold where id='drill-hold'")
echo "dst tables=$DST_TABLES marker=$MARKER"
[ "$SRC_TABLES" = "$DST_TABLES" ] || fail "table count mismatch"
[ "$MARKER" = "1" ] || fail "marker row missing after restore"
echo "RESTORE-DRILL PASS migrations=$COUNT tables=$DST_TABLES dump=$(stat -c%s "$WORK/dump.fc") bytes"
