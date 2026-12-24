#!/usr/bin/env bash
# GD4 relay kill/restart/replay proof (K1/K2) on real PostgreSQL.
# Usage: PG_TEST_URL=jdbc:postgresql://127.0.0.1:PORT/db \
#        PG_TEST_USER=postgres PG_TEST_PASSWORD=... \
#        tools/qa/event-relay-kill-test.sh
# Expects the eventregistry module test classes already built
# (mvn -pl modules/platform/eventregistry -am test-compile) and a
# dependency classpath file at /tmp/gd4b-cp.txt
# (mvn dependency:build-classpath -Dmdep.outputFile=/tmp/gd4b-cp.txt).
set -u
cd "$(dirname "$0")/../.."
CP="modules/platform/eventregistry/target/test-classes:modules/platform/eventregistry/target/classes:$(cat /tmp/gd4b-cp.txt)"
MAIN=com.example.spike.eventregistry.relay.EventRelayKillHarness
cat app/src/main/resources/db/migration/V39__event_outbox.sql \
  app/src/main/resources/db/migration/V40__event_delivery_relay.sql \
  > /tmp/gd4-relay-migrations.sql
MIGRATION=/tmp/gd4-relay-migrations.sql
fail() { echo "KILL-TEST FAIL: $1"; exit 1; }

echo "== setup: source commit, no relay (kill between commit/relay)"
java -cp "$CP" $MAIN setup "$MIGRATION" || fail setup

echo "== send-hang: effect commits, kill -9 before mark SENT"
java -cp "$CP" $MAIN send-hang > /tmp/gd4b-send-hang.log 2>&1 &
PID=$!
for i in $(seq 1 50); do
  grep -q HANGING_BEFORE_MARK_SENT /tmp/gd4b-send-hang.log && break
  sleep 0.2
done
cat /tmp/gd4b-send-hang.log
grep -q EFFECT_COMMITTED /tmp/gd4b-send-hang.log || fail "effect not committed"
kill -9 $PID; wait $PID 2>/dev/null
echo "killed relay process $PID with SIGKILL"

echo "== wait lease expiry (2s), restart relay process"
sleep 3
java -cp "$CP" $MAIN relay-once || fail relay-once

echo "== verify: exactly one effect, SENT, attempts=2"
OUT=$(java -cp "$CP" $MAIN verify) || fail verify
echo "$OUT"
echo "$OUT" | grep -q "EFFECT_COUNT=1" || fail "effect count != 1"
echo "$OUT" | grep -q "DELIVERY_STATUS=SENT" || fail "not SENT"
echo "$OUT" | grep -q "DELIVERY_ATTEMPTS=2" || fail "attempts != 2"
echo "$OUT" | grep -q "INBOX_ROWS=1" || fail "inbox rows != 1"
echo "KILL-TEST PASS"
