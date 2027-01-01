#!/usr/bin/env bash
# Staging deploy / rollback by release symlink. No container, no systemd:
# the same script runs on a laptop and on the EC2 box.
#
#   deploy-staging.sh deploy <bundle.tgz> <release-id>
#   deploy-staging.sh rollback [release-id]   # default: previous release
#   deploy-staging.sh status
#   deploy-staging.sh stop
#
# Layout under $STAGING_DIR (default ~/prodready-staging):
#   releases/<id>/app.jar, releases/<id>/frontend/, release.json
#   current -> releases/<id>     previous (file: last release id)
#   run/app.pid run/app.log run/static.pid
#
# Safety: binds 127.0.0.1 only (the app's default identity mode is the
# dev-header stand-in; staging must never be public until real auth is
# the default). Health gate = /actuator/health UP; on failure the
# previous release is restored automatically and exit code is 1.
set -u

STAGING_DIR="${STAGING_DIR:-$HOME/prodready-staging}"
STAGING_PORT="${STAGING_PORT:-18181}"
STATIC_PORT="${STATIC_PORT:-18182}"
HEALTH_TIMEOUT="${HEALTH_TIMEOUT:-150}"
JAVA_BIN="${JAVA_BIN:-java}"
mkdir -p "$STAGING_DIR/releases" "$STAGING_DIR/run"

log() { echo "[deploy] $*"; }

current_id() {
  if [ -L "$STAGING_DIR/current" ]; then
    basename "$(readlink "$STAGING_DIR/current")"
  else
    echo "none"
  fi
}

stop_pid() {
  local pidfile="$1" name="$2"
  if [ -f "$pidfile" ]; then
    local pid; pid="$(cat "$pidfile")"
    if [ -n "$pid" ] && kill -0 "$pid" 2>/dev/null; then
      kill "$pid" 2>/dev/null || true
      for _ in $(seq 1 30); do
        kill -0 "$pid" 2>/dev/null || break
        sleep 1
      done
      kill -9 "$pid" 2>/dev/null || true
      log "stopped $name pid=$pid"
    fi
    rm -f "$pidfile"
  fi
}

port_listening() {
  python3 - "$1" <<'PY'
import socket, sys
s = socket.socket()
s.settimeout(1)
try:
    sys.exit(0 if s.connect_ex(("127.0.0.1", int(sys.argv[1]))) == 0 else 1)
finally:
    s.close()
PY
}

# A foreign process on our ports must BLOCK the deploy: otherwise the
# health check happily passes against somebody else's app (measured
# 2026-12-23 on the shared EC2: 18081/18082 were another cluster's
# docker-proxy, our app died on bind, health still said UP).
check_ports_ours() {
  local pidfile pid
  for pair in "$STAGING_PORT:app" "$STATIC_PORT:static"; do
    local port="${pair%%:*}" name="${pair##*:}"
    pidfile="$STAGING_DIR/run/$name.pid"
    pid="$(cat "$pidfile" 2>/dev/null || echo '')"
    if port_listening "$port"; then
      if [ -z "$pid" ] || ! kill -0 "$pid" 2>/dev/null; then
        log "BLOCKED port $port already listening and not owned by our $name (pidfile=${pid:-none}); pick free STAGING_PORT/STATIC_PORT"
        return 2
      fi
    fi
  done
  return 0
}

wait_health() {
  local deadline=$(( $(date +%s) + HEALTH_TIMEOUT ))
  while [ "$(date +%s)" -lt "$deadline" ]; do
    if curl -fsS -m 3 "http://127.0.0.1:$STAGING_PORT/actuator/health" 2>/dev/null \
         | grep -q '"status":"UP"' \
       && kill -0 "$(cat "$STAGING_DIR/run/app.pid")" 2>/dev/null; then
      return 0
    fi
    # fail fast if the app process died
    if [ -f "$STAGING_DIR/run/app.pid" ] && \
       ! kill -0 "$(cat "$STAGING_DIR/run/app.pid")" 2>/dev/null; then
      log "app process died during startup; tail of log:"
      tail -n 30 "$STAGING_DIR/run/app.log" || true
      return 1
    fi
    sleep 3
  done
  log "health timeout after ${HEALTH_TIMEOUT}s; tail of log:"
  tail -n 30 "$STAGING_DIR/run/app.log" || true
  return 1
}

start_current() {
  local id; id="$(current_id)"
  stop_pid "$STAGING_DIR/run/app.pid" app
  stop_pid "$STAGING_DIR/run/static.pid" static
  log "starting release=$id port=$STAGING_PORT"
  # 9>&- : never inherit the pipeline heavy-job flock fd -- a daemon
  # holding it blocks every later pipeline run (measured 2026-12-24:
  # staging app kept the lock, next round waited in preflight).
  # App default profile is prod (L60, fail-closed); staging is the
  # H2 dev deployment unless STAGING_PROFILE overrides it (a prod
  # staging must then supply the full prod env itself).
  nohup "$JAVA_BIN" -Xmx1g -jar "$STAGING_DIR/releases/$id/app.jar" \
    --spring.profiles.active="${STAGING_PROFILE:-dev}" \
    --server.port="$STAGING_PORT" --server.address=127.0.0.1 \
    > "$STAGING_DIR/run/app.log" 2>&1 9>&- &
  echo $! > "$STAGING_DIR/run/app.pid"
  if [ -d "$STAGING_DIR/releases/$id/frontend" ]; then
    nohup python3 -m http.server "$STATIC_PORT" --bind 127.0.0.1 \
      --directory "$STAGING_DIR/releases/$id/frontend" \
      > "$STAGING_DIR/run/static.log" 2>&1 9>&- &
    echo $! > "$STAGING_DIR/run/static.pid"
  fi
  if wait_health; then
    log "health UP release=$id pid=$(cat "$STAGING_DIR/run/app.pid")"
    curl -fsS -m 3 "http://127.0.0.1:$STAGING_PORT/actuator/health" || true
    echo
    if [ -f "$STAGING_DIR/run/static.pid" ]; then
      local code
      code="$(curl -s -m 3 -o /dev/null -w '%{http_code}' \
        "http://127.0.0.1:$STATIC_PORT/" || echo 000)"
      echo "static http=$code"
      [ "$code" = "200" ] || { log "static check FAIL (expected 200)"; return 1; }
    fi
    return 0
  fi
  return 1
}

switch_to() {
  local id="$1" prev; prev="$(current_id)"
  if [ "$prev" != "none" ] && [ "$prev" != "$id" ]; then
    echo "$prev" > "$STAGING_DIR/previous"
  fi
  ln -sfn "$STAGING_DIR/releases/$id" "$STAGING_DIR/current"
  log "current: $prev -> $id"
}

cmd="${1:-status}"
case "$cmd" in
  deploy)
    bundle="${2:?bundle.tgz required}"; id="${3:?release-id required}"
    [ -f "$bundle" ] || { log "BLOCKED bundle not found: $bundle"; exit 2; }
    # verify bundle checksum when the sidecar is present
    if [ -f "$bundle.sha256" ]; then
      (cd "$(dirname "$bundle")" && sha256sum -c "$(basename "$bundle").sha256") \
        || { log "FAIL bundle checksum mismatch"; exit 1; }
    fi
    rm -rf "$STAGING_DIR/releases/$id"
    mkdir -p "$STAGING_DIR/releases/$id"
    tar -xzf "$bundle" -C "$STAGING_DIR/releases/$id" \
      || { log "FAIL bundle extract"; exit 1; }
    [ -f "$STAGING_DIR/releases/$id/app.jar" ] \
      || { log "FAIL bundle has no app.jar"; exit 1; }
    check_ports_ours || exit 2
    prev="$(current_id)"
    switch_to "$id"
    if start_current; then
      log "deploy PASS release=$id previous=$prev"
      exit 0
    fi
    log "deploy FAIL release=$id; auto-rollback to $prev"
    if [ "$prev" != "none" ] && [ -d "$STAGING_DIR/releases/$prev" ]; then
      switch_to "$prev"
      start_current && log "auto-rollback PASS release=$prev" \
        || log "auto-rollback FAIL release=$prev (manual intervention)"
    fi
    exit 1
    ;;
  rollback)
    target="${2:-}"
    if [ -z "$target" ]; then
      target="$(cat "$STAGING_DIR/previous" 2>/dev/null || echo none)"
    fi
    if [ "$target" = "none" ] || [ ! -d "$STAGING_DIR/releases/$target" ]; then
      log "BLOCKED no rollback target ($target)"; exit 2
    fi
    check_ports_ours || exit 2
    switch_to "$target"
    if start_current; then
      log "rollback PASS release=$target"; exit 0
    fi
    log "rollback FAIL release=$target"; exit 1
    ;;
  status)
    id="$(current_id)"
    echo "staging_dir=$STAGING_DIR current=$id previous=$(cat "$STAGING_DIR/previous" 2>/dev/null || echo none)"
    echo "releases: $(ls "$STAGING_DIR/releases" 2>/dev/null | tr '\n' ' ')"
    if [ -f "$STAGING_DIR/run/app.pid" ]; then
      pid="$(cat "$STAGING_DIR/run/app.pid")"
      echo "app pid=$pid alive=$(kill -0 "$pid" 2>/dev/null && echo yes || echo no)"
      ps -o pid,etime,cmd -p "$pid" 2>/dev/null | tail -n 1 || true
    fi
    curl -fsS -m 3 "http://127.0.0.1:$STAGING_PORT/actuator/health" \
      && echo || echo "health: DOWN/unreachable"
    ;;
  stop)
    stop_pid "$STAGING_DIR/run/app.pid" app
    stop_pid "$STAGING_DIR/run/static.pid" static
    log "stopped"
    ;;
  *)
    echo "usage: $0 deploy <bundle.tgz> <release-id> | rollback [id] | status | stop" >&2
    exit 2
    ;;
esac
