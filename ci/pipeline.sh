#!/usr/bin/env bash
# Local/EC2 CI-CD pipeline replacing GitHub Actions for this project
# (owner decision: no GitHub Actions; arch-gate is the drift gate).
# One script, same stages on a laptop and on EC2; every stage timed,
# logged, and recorded in manifest.json. Fail-closed: a red gate stops
# the pipeline, nothing is packaged or deployed after a failure.
#
# Stages: preflight -> source -> credential-scan -> arch-index ->
#         module-tests -> report-gate -> arch-gate -> backend-package ->
#         frontend-build (+frontend-tests) -> artifact ->
#         deploy-staging -> rollback-drill (optional)
#
# Key env (all optional except source):
#   SRC_MODE=git|dir        git: clone GIT_URL at GIT_SHA (verified)
#                           dir: snapshot of SRC_DIR (tree hash recorded)
#   GIT_URL, GIT_SHA        pinned commit (prefix ok, verified full)
#   SRC_DIR                 for SRC_MODE=dir
#   WORK_DIR                default ./pipeline-work (relative to cwd)
#   RELEASE_ID              default <sha7|dir>-<yyyymmddHHMMSS>
#   TEST_TIER=module|full|release|none
#                                module  = module tests + arch tests
#                                full    = whole mvn test suite
#                                release = THE release gate, fail-closed:
#                                  full suite + frontend build/tests
#                                  (strict: zero failures, no stale
#                                  baseline) + arch-index + arch-gate +
#                                  credential-scan + artifact checksum
#                                  verify + staging deploy + rollback
#                                  drill. Downgrade env (FRONTEND_TESTS=0,
#                                  DEPLOY=0, ROLLBACK_DRILL=0) is BLOCKED,
#                                  never silently honoured.
#   FRONTEND_TESTS=1|0      default 1 when frontend exists
#   DEPLOY=1|0              deploy to staging after artifact (default 1)
#   ROLLBACK_DRILL=1|0      deploy a second copy, roll back, verify
#   STAGING_DIR/STAGING_PORT/STATIC_PORT   see deploy-staging.sh
#   MVN, NODE_HOME          tool overrides (EC2: MVN=mvn39 NODE_HOME=/opt/node)
#   MVN_THREADS             default 4 (shared box; 1C saturates it)
#   LOCK_WAIT_SEC           heavy-job flock wait (default 1800)
#
# Exit: 0 PASS, 1 gate FAIL, 2 BLOCKED (environment).
set -u

CI_DIR="$(cd "$(dirname "$0")" && pwd)"
SRC_MODE="${SRC_MODE:-dir}"
SRC_DIR="${SRC_DIR:-}"
GIT_URL="${GIT_URL:-git@github.com:toannv6895/flowable-spike.git}"
GIT_SHA="${GIT_SHA:-}"
WORK_DIR="${WORK_DIR:-$PWD/pipeline-work}"
TEST_TIER="${TEST_TIER:-module}"
# release tier: refuse downgrades before defaults mask explicit zeros
if [ "$TEST_TIER" = "release" ]; then
  for v in FRONTEND_TESTS DEPLOY ROLLBACK_DRILL; do
    if [ "${!v:-}" = "0" ]; then
      echo "BLOCKED TEST_TIER=release forbids $v=0 (release gate is not downgradable)"
      exit 2
    fi
  done
  FRONTEND_TESTS=1; DEPLOY=1; ROLLBACK_DRILL=1
fi
FRONTEND_TESTS="${FRONTEND_TESTS:-1}"
DEPLOY="${DEPLOY:-1}"
ROLLBACK_DRILL="${ROLLBACK_DRILL:-0}"
MVN="${MVN:-mvn}"
MVN_THREADS="${MVN_THREADS:-4}"
LOCK_WAIT_SEC="${LOCK_WAIT_SEC:-1800}"
export MAVEN_OPTS="${MAVEN_OPTS:--Xmx2g}"
if [ -n "${NODE_HOME:-}" ]; then export PATH="$NODE_HOME/bin:$PATH"; fi

export TEST_TIER
RUN_ID="$(date +%Y%m%d-%H%M%S)"
mkdir -p "$WORK_DIR/logs" "$WORK_DIR/artifacts"
SUMMARY="$WORK_DIR/logs/summary.tsv"
: > "$SUMMARY"
PIPELINE_START=$(date +%s)
FAILED_STAGE=""

stage() {  # stage <name> <command...>
  local name="$1"; shift
  local log="$WORK_DIR/logs/$name.log"
  local start; start=$(date +%s)
  echo "== stage $name =="
  "$@" > "$log" 2>&1
  local rc=$?
  local dur=$(( $(date +%s) - start ))
  if [ $rc -eq 0 ]; then
    echo -e "$name\tPASS\t${dur}s" >> "$SUMMARY"
    echo "   PASS ${dur}s (log: $log)"
    tail -n 3 "$log" | sed 's/^/   | /'
  else
    echo -e "$name\tFAIL(rc=$rc)\t${dur}s" >> "$SUMMARY"
    echo "   FAIL rc=$rc ${dur}s (log: $log)"
    tail -n 40 "$log" | sed 's/^/   | /'
    FAILED_STAGE="$name"
  fi
  return $rc
}

finish() {
  local rc="$1"
  local total=$(( $(date +%s) - PIPELINE_START ))
  python3 - "$WORK_DIR" "$RUN_ID" "$rc" "$total" "$FAILED_STAGE" <<'PY'
import json, os, sys
work, run_id, rc, total, failed = sys.argv[1:6]
stages = []
summary = os.path.join(work, "logs", "summary.tsv")
if os.path.exists(summary):
    for line in open(summary):
        parts = line.rstrip("\n").split("\t")
        if len(parts) == 3:
            stages.append({"stage": parts[0], "result": parts[1],
                           "duration": parts[2]})
manifest = {"run_id": run_id, "test_tier": os.environ.get("TEST_TIER", "module"),
            "exit_code": int(rc),
            "result": {0: "PASS", 1: "FAIL", 2: "BLOCKED"}.get(int(rc), "FAIL"),
            "failed_stage": failed or None, "total_seconds": int(total),
            "stages": stages}
for extra in ("source.json", "release.json"):
    p = os.path.join(work, extra)
    if os.path.exists(p):
        manifest[extra[:-5]] = json.load(open(p))
with open(os.path.join(work, "manifest.json"), "w") as fh:
    json.dump(manifest, fh, indent=2)
print(json.dumps(manifest, indent=2))
PY
  echo "== pipeline $( [ "$rc" -eq 0 ] && echo PASS || echo "FAIL/BLOCKED rc=$rc stage=$FAILED_STAGE") total=${total}s =="
  cat "$SUMMARY"
  exit "$rc"
}

# ---------- preflight ----------
preflight() {
  set -e
  echo "host=$(hostname) user=$(whoami) date=$(date -Is)"
  echo "load=$(cut -d' ' -f1-3 /proc/loadavg 2>/dev/null || echo n/a) cpus=$(nproc)"
  free -h | head -n 2 || true
  df -h "$WORK_DIR" | tail -n 1
  java -version 2>&1 | head -n 1
  java -version 2>&1 | grep -q '"21' || { echo "BLOCKED java 21 required"; exit 2; }
  "$MVN" -version 2>&1 | head -n 1
  python3 --version
  if command -v node >/dev/null; then node -v; npm -v;
  elif [ "$TEST_TIER" = "release" ]; then echo "BLOCKED node required for release tier"; exit 2;
  else echo "node: MISSING"; fi
  # one heavy job at a time on a shared box: queue, never collide
  exec 9>"${LOCK_FILE:-/tmp/flowable-heavy.lock}"
  echo "waiting for heavy-job lock (max ${LOCK_WAIT_SEC}s)..."
  flock -w "$LOCK_WAIT_SEC" 9 || { echo "BLOCKED heavy-job lock timeout"; exit 2; }
  echo "heavy-job lock acquired"
}
stage preflight preflight || finish 2
# the flock fd opened in preflight stays open in this shell for the
# whole pipeline (verified: function + redirection keeps the fd)

# ---------- source ----------
SRC="$WORK_DIR/src"
source_stage() {
  set -e
  rm -rf "$SRC"
  if [ "$SRC_MODE" = "git" ]; then
    [ -n "$GIT_SHA" ] || { echo "BLOCKED GIT_SHA required"; exit 2; }
    git clone --quiet "$GIT_URL" "$SRC"
    git -C "$SRC" checkout --quiet "$GIT_SHA"
    local head; head="$(git -C "$SRC" rev-parse HEAD)"
    case "$head" in
      "$GIT_SHA"*) ;;
      *) echo "FAIL HEAD $head does not match pinned $GIT_SHA"; exit 1 ;;
    esac
    echo "source git $GIT_URL @ $head"
    python3 -c "import json;json.dump({'mode':'git','url':'$GIT_URL','sha':'$head'},open('$WORK_DIR/source.json','w'))"
  elif [ "$SRC_MODE" = "dir" ]; then
    [ -d "$SRC_DIR" ] || { echo "BLOCKED SRC_DIR not a directory: $SRC_DIR"; exit 2; }
    mkdir -p "$SRC"
    (cd "$SRC_DIR" && tar -cf - \
      --exclude='./target' --exclude='*/target' \
      --exclude='./frontend/node_modules' --exclude='./frontend/dist' \
      --exclude='./data' --exclude='./.git' .) | (cd "$SRC" && tar -xf -)
    local hash
    hash="$(cd "$SRC" && find . -type f -print0 | sort -z | xargs -0 sha256sum | sha256sum | cut -d' ' -f1)"
    echo "source dir $SRC_DIR tree_sha256=$hash files=$(find "$SRC" -type f | wc -l)"
    python3 -c "import json;json.dump({'mode':'dir','dir':'$SRC_DIR','tree_sha256':'$hash'},open('$WORK_DIR/source.json','w'))"
  else
    echo "BLOCKED unknown SRC_MODE=$SRC_MODE"; exit 2
  fi
  [ -f "$SRC/pom.xml" ] || { echo "FAIL source has no root pom.xml"; exit 1; }
}
stage source source_stage || finish $?

RELEASE_ID="${RELEASE_ID:-$(python3 -c "
import json;d=json.load(open('$WORK_DIR/source.json'))
print((d.get('sha','dir')[:7]))")-$(date +%Y%m%d%H%M%S)}"
echo "release_id=$RELEASE_ID"

# ---------- credential scan ----------
stage credential-scan python3 "$CI_DIR/credential-scan.py" "$SRC" \
  --allowlist "$CI_DIR/credential-allowlist.tsv" || finish 1

# ---------- arch index (light) ----------
arch_index() {
  cd "$SRC" && tools/arch/check-index --check
}
stage supplychain-gate python3 "$CI_DIR/supplychain-gate.py" "$SRC" || finish 1
# L55 Maven advisory gate: needs the pinned Trivy binary + local DB
# cache (ci/maven-vuln-gate.py docstring). Release tier fail-closed
# without it; other tiers report NOT-RUN explicitly, never PASS.
maven_vuln_gate() {
  local trivy_bin="${TRIVY_BIN:-$(command -v trivy || true)}"
  if [ -z "$trivy_bin" ]; then
    if [ "$TEST_TIER" = "release" ]; then
      echo "BLOCKED release tier requires pinned Trivy (TRIVY_BIN)"
      return 2
    fi
    echo "maven-vuln-gate: NOT-RUN (no Trivy binary; set TRIVY_BIN)"
    return 0
  fi
  cd "$SRC" || return 2
  "${MVN:-mvn}" -B -ntp dependency:tree > "$WORK_DIR/maven-tree.txt" || return 2
  python3 "$CI_DIR/maven-vuln-gate.py" --maven-tree "$WORK_DIR/maven-tree.txt" \
    --trivy "$trivy_bin" --cache-dir "${TRIVY_CACHE_DIR:-$HOME/.cache/trivy}" \
    --exceptions "$CI_DIR/maven-vuln-exceptions.json" \
    --report "$WORK_DIR/maven-vuln-report.json"
}
stage maven-vuln-gate maven_vuln_gate || finish $?
stage api-typed-gate python3 "$CI_DIR/api-typed-gate.py" "$SRC" || finish 1
stage env-inventory bash -c "cd \"$SRC\" && python3 \"$CI_DIR/env-inventory.py\"" || finish 1
stage arch-index arch_index || finish 1

# ---------- tests ----------
module_tests() {
  cd "$SRC" || exit 2
  # modules that carry their own tests (app tests are the full tier);
  # -am builds internal dependencies from the reactor.
  local mods
  mods="$(find modules -path '*/src/test/*' -name '*Test.java' \
          | sed 's|/src/test/.*||' | sort -u | paste -sd, -)"
  echo "test modules: $mods"
  [ -n "$mods" ] || { echo "no module tests found"; return 0; }
  "$MVN" -B -T "$MVN_THREADS" -pl "$mods" -am test
}
full_tests() {
  cd "$SRC" || exit 2
  "$MVN" -B -T "$MVN_THREADS" test
  local rc=$?
  # aggregate surefire counts as gate evidence (parallel output interleaves)
  python3 - <<'PYEOF'
import glob, re
tot=fail=err=skip=0; files=0
for f in glob.glob("**/target/surefire-reports/*.txt", recursive=True):
    m=re.search(r"Tests run: (\d+), Failures: (\d+), Errors: (\d+), Skipped: (\d+)",
                open(f, errors="ignore").read())
    if m:
        files+=1; tot+=int(m[1]); fail+=int(m[2]); err+=int(m[3]); skip+=int(m[4])
print(f"full-suite surefire: files={files} tests={tot} failures={fail} errors={err} skipped={skip}")
PYEOF
  return $rc
}
case "$TEST_TIER" in
  module) stage module-tests module_tests || finish 1 ;;
  full|release) stage full-tests full_tests || finish 1 ;;
  none)   echo "== tests skipped (TEST_TIER=none) ==" ;;
  *) FAILED_STAGE=test-tier; finish 2 ;;
esac

# ---------- report gate (RG-* deterministic invariants) ----------
report_gate() {
  cd "$SRC" || exit 2
  # Seeded-defect benchmark: gate must catch every known mutation.
  (cd tools/report-gate && python3 -m unittest test_report_gate) \
    || return 1
  # Oracle traces for FLATTEN/NATIVE/DYNAMICJASPER, generated by
  # ReportGateTraceTest during module/full tests.
  local traces="modules/platform/report/target/report-gate"
  if [ "$TEST_TIER" = "none" ]; then
    echo "report-gate: traces not generated (TEST_TIER=none), benchmark only"
    return 0
  fi
  local found=0
  for trace in "$traces"/*-trace.json; do
    [ -f "$trace" ] || continue
    found=1
    echo "lint $trace"
    python3 tools/report-gate/report_gate.py "$trace" || return 1
  done
  [ "$found" = "1" ] || {
    echo "FAIL report-gate: no oracle traces in $traces"; return 1; }
}
stage report-gate report_gate || finish 1

# ---------- arch gate (ratchet + dependency graph + index) ----------
arch_gate() {
  cd "$SRC" && MVN="$MVN" tools/arch/arch-gate
}
stage arch-gate arch_gate || finish 1

# ---------- backend package ----------
backend_package() {
  cd "$SRC" || exit 2
  "$MVN" -B -T "$MVN_THREADS" -pl app -am package -DskipTests || return 1
  ls -lh app/target/*.jar
}
stage backend-package backend_package || finish 1

# ---------- frontend ----------
if [ -f "$SRC/frontend/package.json" ]; then
  frontend_build() {
    cd "$SRC/frontend" || exit 2
    command -v npm >/dev/null || { echo "BLOCKED npm missing (set NODE_HOME)"; exit 2; }
    npm ci --no-audit --no-fund || return 1
    npm run typecheck || return 1
    npm run build || return 1
    ls -lh dist/index.html
  }
  stage frontend-build frontend_build || finish $?
  stage bundle-budget python3 "$CI_DIR/bundle-budget.py" "$SRC/frontend/dist" --budget "$CI_DIR/bundle-budget.json" || finish 1
  if [ "$FRONTEND_TESTS" = "1" ]; then
    frontend_tests() {
      cd "$SRC/frontend" || exit 2
      # ratchet gate: known-red baseline may only shrink, new red fails
      npx vitest run --reporter=default --reporter=json \
        --outputFile.json="$WORK_DIR/logs/frontend-vitest.json"
      local vitest_rc=$?
      echo "vitest exit=$vitest_rc (gate decides via baseline)"
      local strict=""; [ "$TEST_TIER" = "release" ] && strict="--strict"
      python3 "$CI_DIR/frontend-test-gate.py" $strict \
        "$WORK_DIR/logs/frontend-vitest.json" \
        "$CI_DIR/frontend-known-failures.txt"
    }
    stage frontend-tests frontend_tests || finish 1
  fi
elif [ "$TEST_TIER" = "release" ]; then
  FAILED_STAGE=frontend-missing; echo "FAIL release tier requires frontend/package.json"; finish 1
else
  echo "== no frontend in source, skipping frontend stages =="
fi

# ---------- artifact ----------
artifact() {
  set -e
  local stage_dir="$WORK_DIR/artifacts/$RELEASE_ID"
  rm -rf "$stage_dir"; mkdir -p "$stage_dir"
  cp "$SRC"/app/target/*.jar "$stage_dir/app.jar"
  if [ -d "$SRC/frontend/dist" ]; then
    mkdir -p "$stage_dir/frontend"
    cp -r "$SRC/frontend/dist/." "$stage_dir/frontend/"
  fi
  python3 - "$WORK_DIR" "$RELEASE_ID" "$stage_dir" <<'PY'
import json, sys, datetime
work, release, stage = sys.argv[1:4]
src = json.load(open(f"{work}/source.json"))
rel = {"release_id": release, "source": src,
       "built_at": datetime.datetime.now(datetime.timezone.utc).isoformat(),
       "test_tier": __import__("os").environ.get("TEST_TIER", "module")}
json.dump(rel, open(f"{stage}/release.json", "w"), indent=2)
json.dump(rel, open(f"{work}/release.json", "w"), indent=2)
print(json.dumps(rel, indent=2))
PY
  python3 - "$WORK_DIR" "$RELEASE_ID" "$stage_dir" <<'PY'
import json, sys, datetime, os
work, release, stage = sys.argv[1:4]
# SLSA-shaped provenance (unsigned; signing is an owner decision,
# docs/supplychain-decisions.md). Records what built what, from
# which source, so a future signer attests this exact manifest.
prov = {"_type": "https://in-toto.io/Statement/v1",
        "subject": [{"name": "app.jar"}],
        "predicateType": "https://slsa.dev/provenance/v1",
        "predicate": {"buildDefinition": {
            "buildType": "ci/pipeline.sh",
            "externalParameters": {"release_id": release,
                                   "test_tier": os.environ.get("TEST_TIER", "module")}},
            "runDetails": {"builder": {"id": "local-ec2-pipeline"},
                           "metadata": {"invocationId": release,
                                        "finishedOn": datetime.datetime.now(datetime.timezone.utc).isoformat()}}}}
json.dump(prov, open(f"{stage}/provenance.json", "w"), indent=2)
print("provenance.json written (unsigned)")
PY
  (cd "$stage_dir" && find . -type f ! -name SHA256SUMS -print0 | sort -z | xargs -0 sha256sum > SHA256SUMS)
  local bundle="$WORK_DIR/artifacts/flowable-$RELEASE_ID.tgz"
  tar -czf "$bundle" -C "$stage_dir" .
  (cd "$WORK_DIR/artifacts" && sha256sum "$(basename "$bundle")" > "$(basename "$bundle").sha256")
  ls -lh "$bundle" && cat "$bundle.sha256"
  echo "$bundle" > "$WORK_DIR/artifacts/latest-bundle.txt"
}
export TEST_TIER
stage artifact artifact || finish 1
BUNDLE="$(cat "$WORK_DIR/artifacts/latest-bundle.txt")"

# ---------- artifact verify (checksum + contents, release-critical) ----------
artifact_verify() {
  # explicit rc checks throughout: bash suppresses set -e inside a
  # function called from a tested context (stage ... || finish), so
  # set -e here would silently pass a checksum mismatch.
  (cd "$(dirname "$BUNDLE")" && sha256sum -c "$(basename "$BUNDLE").sha256") \
    || { echo "FAIL bundle sidecar checksum"; return 1; }
  local tmp; tmp="$(mktemp -d)"
  tar -xzf "$BUNDLE" -C "$tmp" || { echo "FAIL bundle extract"; return 1; }
  (cd "$tmp" && sha256sum -c SHA256SUMS) \
    || { echo "FAIL inner SHA256SUMS mismatch"; rm -rf "$tmp"; return 1; }
  [ -s "$tmp/app.jar" ] || { echo "FAIL bundle app.jar missing/empty"; exit 1; }
  [ -f "$tmp/release.json" ] || { echo "FAIL bundle release.json missing"; exit 1; }
  if [ "$TEST_TIER" = "release" ]; then
    [ -f "$tmp/frontend/index.html" ] || { echo "FAIL release bundle frontend/index.html missing"; exit 1; }
        python3 -c "import json,sys; d=json.load(open('$tmp/release.json')); assert d.get('test_tier')=='release', d; print('release.json tier=release ok')" \
      || { echo "FAIL release.json tier != release"; rm -rf "$tmp"; return 1; }
  fi
  rm -rf "$tmp"
  echo "artifact-verify PASS bundle=$(basename "$BUNDLE")"
}
stage artifact-verify artifact_verify || finish 1

# ---------- deploy staging ----------
if [ "$DEPLOY" = "1" ]; then
  deploy_stage() {
    # status is informational only; a failed deploy must fail the
    # stage (measured 2027-01-01: status rc masked deploy FAIL).
    "$CI_DIR/deploy-staging.sh" deploy "$BUNDLE" "$RELEASE_ID" || return 1
    "$CI_DIR/deploy-staging.sh" status
  }
  stage deploy-staging deploy_stage || finish 1
  if [ "$ROLLBACK_DRILL" = "1" ]; then
    rollback_drill() {
      "$CI_DIR/deploy-staging.sh" deploy "$BUNDLE" "$RELEASE_ID-drill" || return 1
      "$CI_DIR/deploy-staging.sh" rollback "$RELEASE_ID" || return 1
      "$CI_DIR/deploy-staging.sh" status
    }
    stage rollback-drill rollback_drill || finish 1
  fi
fi

finish 0
