#!/usr/bin/env bash
# Breaking-rule probes for DependencyGraphTest (step8-design.md
# section 6): each probe copies the tree, breaks one rule, and must
# turn the dependency test red with the expected violation marker.
# Probes 4 and 5 compile green through the transitive classpath; only
# the dependency test may catch them. Run on EC2 or a machine with a
# warm Maven cache; MVN overrides the Maven binary.
#
#   tools/arch/probe-dependency-rules.sh [probe-number ...]
#   (default: baseline + probes 1-7)
set -u
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
MVN="${MVN:-mvn}"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
failures=0

copy_tree() {
  rm -rf "$WORK/tree"
  mkdir -p "$WORK/tree"
  tar -cf - -C "$ROOT" \
    --exclude='./frontend/node_modules' --exclude='*/target' \
    --exclude='./data' --exclude='./.git' . \
    | tar -xf - -C "$WORK/tree"
}

run_test() { # $1 = log file; returns mvn exit code
  (cd "$WORK/tree" && "$MVN" -B -pl app -am \
    -Dtest=DependencyGraphTest -Dsurefire.useFile=false test) \
    >"$1" 2>&1
}

add_dependency() { # $1 = pom path, $2 = artifactId
  python3 - "$WORK/tree/$1" "$2" <<'PY'
import pathlib, sys
pom = pathlib.Path(sys.argv[1])
text = pom.read_text()
dep = ("        <dependency>\n"
       "            <groupId>com.example</groupId>\n"
       f"            <artifactId>{sys.argv[2]}</artifactId>\n"
       "        </dependency>\n")
assert "    </dependencies>" in text
pom.write_text(text.replace("    </dependencies>",
                            dep + "    </dependencies>", 1))
PY
}

expect_red() { # $1 = probe label, $2 = marker
  local log="$WORK/probe.log"
  run_test "$log"
  local status=$?
  if [ "$status" -ne 0 ] && grep -qF "$2" "$log"; then
    echo "PROBE $1 PASS (red as expected, marker: $2)"
  else
    echo "PROBE $1 FAIL (mvn exit $status, marker '$2' not found)"
    grep -E "violation|ERROR|BUILD" "$log" | head -20
    failures=$((failures + 1))
  fi
}

selected=" $* "
want() { [ "$selected" = "  " ] || case "$selected" in *" $1 "*) true;; *) false;; esac; }

if want 0; then
  copy_tree
  run_test "$WORK/baseline.log"
  if [ $? -eq 0 ]; then
    echo "PROBE 0 baseline PASS (unmutated tree green)"
  else
    echo "PROBE 0 baseline FAIL (unmutated tree must be green)"
    grep -E "violation|ERROR|BUILD" "$WORK/baseline.log" | head -20
    failures=$((failures + 1))
  fi
fi

# 1: reverse-tier edge, core -> platform (dmn -> web), still acyclic.
if want 1; then
  copy_tree
  add_dependency modules/core/dmn/pom.xml spike-web
  expect_red "1 reverse-tier" "[tier] dmn->web"
fi

# 2: surface -> surface outside the frozen allowlist (work -> hub).
if want 2; then
  copy_tree
  add_dependency modules/surface/work/pom.xml spike-hub
  expect_red "2 surface-allowlist" "[allowlist] work->hub"
fi

# 3: two-module cycle (content -> form, form -> content already).
# The Maven reactor itself rejects the cycle before any test runs;
# DependencyGraphTest's acyclic check is the second net for runs
# that bypass the reactor (mvn -f app/pom.xml with installed jars).
if want 3; then
  copy_tree
  add_dependency modules/platform/content/pom.xml spike-form
  expect_red "3 cycle" "cyclic reference"
fi

# 4: undeclared external import that compiles via transitive
# spring-context -> spring-core (kernel declares neither spring-core
# nor may it: framework allowlist is spring-context + jackson).
if want 4; then
  copy_tree
  cat > "$WORK/tree/modules/kernel/kernel/src/main/java/com/example/spike/kernel/ProbeImport.java" <<'EOF'
package com.example.spike.kernel;

import org.springframework.core.io.Resource;

final class ProbeImport {
    Resource resource;
}
EOF
  expect_red "4 undeclared-import" \
    "[import-pom] kernel imports org.springframework:spring-core"
fi

# 5: internal import through a transitive dependency: page -> form
# -> content, page imports content.api without declaring spike-content.
if want 5; then
  copy_tree
  cat > "$WORK/tree/modules/platform/page/src/main/java/com/example/spike/page/ProbeImport.java" <<'EOF'
package com.example.spike.page;

import com.example.spike.content.api.ContentDefinitions;

final class ProbeImport {
    ContentDefinitions definitions;
}
EOF
  expect_red "5 transitive-internal" \
    "[import-pom] page imports module content"
fi

# 6: expired exception must not waive the allowlist (work -> hub).
if want 6; then
  copy_tree
  add_dependency modules/surface/work/pom.xml spike-hub
  printf 'work\thub\tprobe\t%s\t2020-01-01\tprobe\n' \
    "docs/adr/README.md" \
    >> "$WORK/tree/tools/arch/architecture-exceptions.tsv"
  expect_red "6 expired-exception" "[exception] work->hub expired"
fi

# 7: FQCN string literal naming another module's internal layer.
if want 7; then
  copy_tree
  cat > "$WORK/tree/modules/surface/work/src/main/java/com/example/spike/work/ProbeLiteral.java" <<'EOF'
package com.example.spike.work;

final class ProbeLiteral {
    static final String TARGET =
            "com.example.spike.design.application.VersionedModelDefinitionService";
}
EOF
  expect_red "7 fqcn-literal" "[literal]"
fi

if [ "$failures" -ne 0 ]; then
  echo "probe-dependency-rules: $failures probe(s) FAILED"
  exit 1
fi
echo "probe-dependency-rules: all selected probes PASS"
