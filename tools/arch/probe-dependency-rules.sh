#!/usr/bin/env bash
# Breaking-rule probes for DependencyGraphTest (step8-design.md
# section 6): each probe copies the tree, breaks one rule, and must
# turn the dependency test red with the expected violation marker.
# Probes 4 and 5 compile green through the transitive classpath; only
# the dependency test may catch them. Probes 8-13 are the api-gate
# adversarial regressions: shadow/split-package classes in another
# module's package (8, 9, 13) and edges hidden in a Maven profile,
# dependencyManagement or the root pom (10-12) also compile green;
# only the dependency test may catch them. Run on EC2 or a machine
# with a warm Maven cache; MVN overrides the Maven binary, MVN_ARGS
# adds Maven arguments (parallelism/heap on EC2).
#
#   tools/arch/probe-dependency-rules.sh [probe-number ...]
#   (default: baseline + probes 1-13)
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
  # shellcheck disable=SC2086 # MVN_ARGS is a word list by design
  (cd "$WORK/tree" && "$MVN" -B -pl app -am ${MVN_ARGS:-} \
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

add_pom_block() { # $1 = pom path, $2 = file holding the XML block
  python3 - "$WORK/tree/$1" "$2" <<'PY'
import pathlib, sys
pom = pathlib.Path(sys.argv[1])
block = pathlib.Path(sys.argv[2]).read_text()
text = pom.read_text()
assert "</project>" in text
pom.write_text(text.replace("</project>", block + "</project>", 1))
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

# 8: shadow class: a second copy of work.api.ApiPaths (BASE changed)
# declared from the hub jar. Compiles green; classpath order would
# decide which copy loads. Must red as duplicate FQCN + outside
# module 'hub' package.
if want 8; then
  copy_tree
  mkdir -p "$WORK/tree/modules/surface/hub/src/main/java/com/example/spike/work/api"
  cat > "$WORK/tree/modules/surface/hub/src/main/java/com/example/spike/work/api/ApiPaths.java" <<'EOF'
package com.example.spike.work.api;

public final class ApiPaths {
    public static final String BASE = "/api/shadow";

    private ApiPaths() {
    }
}
EOF
  expect_red "8 shadow-duplicate-fqcn" \
    "[shadow] duplicate FQCN com.example.spike.work.api.ApiPaths"
fi

# 9: split package: a new class in work's package declared from the
# hub jar (no duplicate FQCN, still another module's package).
if want 9; then
  copy_tree
  mkdir -p "$WORK/tree/modules/surface/hub/src/main/java/com/example/spike/work/api"
  cat > "$WORK/tree/modules/surface/hub/src/main/java/com/example/spike/work/api/ProbeShadow.java" <<'EOF'
package com.example.spike.work.api;

public final class ProbeShadow {
    private ProbeShadow() {
    }
}
EOF
  expect_red "9 split-package" \
    "outside module 'hub' package com.example.spike.hub"
fi

# 10: edge through a Maven profile activeByDefault (work -> hub):
# a real Maven edge, so the allowlist law must see it.
if want 10; then
  copy_tree
  cat > "$WORK/block.xml" <<'EOF'
    <profiles>
        <profile>
            <id>probe</id>
            <activation>
                <activeByDefault>true</activeByDefault>
            </activation>
            <dependencies>
                <dependency>
                    <groupId>com.example</groupId>
                    <artifactId>spike-hub</artifactId>
                </dependency>
            </dependencies>
        </profile>
    </profiles>
EOF
  add_pom_block modules/surface/work/pom.xml "$WORK/block.xml"
  expect_red "10 profile-edge" "[allowlist] work->hub"
fi

# 11: dependencyManagement in a module pom (would reshape the
# declared edge's scope/version outside the law): forbidden section.
if want 11; then
  copy_tree
  cat > "$WORK/block.xml" <<'EOF'
    <dependencyManagement>
        <dependencies>
            <dependency>
                <groupId>com.example</groupId>
                <artifactId>spike-hub</artifactId>
                <version>0.1.0-SNAPSHOT</version>
            </dependency>
        </dependencies>
    </dependencyManagement>
EOF
  add_pom_block modules/surface/work/pom.xml "$WORK/block.xml"
  expect_red "11 dependency-management" \
    "work pom.xml section <dependencyManagement> is forbidden"
fi

# 12: profile in the root pom: inherited by every module, so the
# section is forbidden there even when not active by default (the
# static law reads the pom, activation does not matter).
if want 12; then
  copy_tree
  cat > "$WORK/block.xml" <<'EOF'
    <profiles>
        <profile>
            <id>probe</id>
            <dependencies>
                <dependency>
                    <groupId>com.example</groupId>
                    <artifactId>spike-hub</artifactId>
                </dependency>
            </dependencies>
        </profile>
    </profiles>
EOF
  add_pom_block pom.xml "$WORK/block.xml"
  expect_red "12 root-profile" \
    "root pom.xml section <profiles> is forbidden"
fi

# 13: package declaration lying about its path: file sits inside
# hub's own package tree but declares work.api, so the class file
# lands in work's package in the hub jar.
if want 13; then
  copy_tree
  cat > "$WORK/tree/modules/surface/hub/src/main/java/com/example/spike/hub/api/ProbeMismatch.java" <<'EOF'
package com.example.spike.work.api;

public final class ProbeMismatch {
    private ProbeMismatch() {
    }
}
EOF
  expect_red "13 package-path-mismatch" \
    "declares package com.example.spike.work.api but sits in path package com.example.spike.hub.api"
fi

if [ "$failures" -ne 0 ]; then
  echo "probe-dependency-rules: $failures probe(s) FAILED"
  exit 1
fi
echo "probe-dependency-rules: all selected probes PASS"
