#!/usr/bin/env python3
"""Local supply-chain gate (Robert L55/L56/L57 ratchet, extended T5
2027-01-01). No GitHub CI / paid scanning (owner decision): runs
locally, in pre-push, and in ci/pipeline.sh on EC2. Fail-closed,
no network needed:
  * frontend/package-lock.json exists, lockfileVersion >= 3
  * every locked npm package carries an allowlisted license and an
    integrity hash
  * frontend/package.json pins exact versions (no ^ ~ * ranges) --
    L56 transitive/toolchain pinning floor
  * Dockerfile FROM lines are digest-pinned (@sha256:) -- L56
  * root pom.xml keeps the Maven enforcer plugin; root LICENSE exists
  * --sbom PATH writes a CycloneDX 1.5 inventory: npm components from
    the lockfile plus Maven components parsed from
    --maven-list FILE (mvn dependency:list output) when given -- L55
Vulnerability scanning runs as ci/vuln-scan.py (npm audit + Maven
dependency list review); artifact signing / LGPL policy remain
decision-blocked for the owner (docs/supplychain-decisions.md).
Exit: 0 PASS, 1 FAIL, 2 BLOCKED (missing input)."""
import argparse, json, re, sys
from pathlib import Path

ALLOWED = {"MIT", "MIT-0", "ISC", "Apache-2.0", "BSD-2-Clause",
           "BSD-3-Clause", "BlueOak-1.0.0", "0BSD", "MPL-2.0",
           "CC-BY-4.0", "Unlicense"}

def license_ok(expr):
    if not expr:
        return False
    parts = [p.strip("() ") for p in expr.replace(" OR ", "|")
             .replace(" AND ", "|").split("|")]
    return all(p in ALLOWED for p in parts if p)

def check(root):
    errors, components = [], []
    lock = root / "frontend/package-lock.json"
    if not lock.is_file():
        return ["frontend/package-lock.json missing"], []
    data = json.loads(lock.read_text())
    if (data.get("lockfileVersion") or 0) < 3:
        errors.append("lockfileVersion < 3")
    for path, pkg in sorted((data.get("packages") or {}).items()):
        if not path:
            continue
        name = path.split("node_modules/")[-1]
        lic = pkg.get("license")
        if not license_ok(lic):
            errors.append(f"{name}: license not allowlisted: {lic!r}")
        if not pkg.get("integrity"):
            errors.append(f"{name}: missing integrity hash")
        components.append({"type": "library", "name": name,
                           "version": pkg.get("version"),
                           "licenses": [{"license": {"id": lic}}],
                           "purl": f"pkg:npm/{name}@{pkg.get('version')}"})
    pkg_json = root / "frontend/package.json"
    if pkg_json.is_file():
        spec = json.loads(pkg_json.read_text())
        for section in ("dependencies", "devDependencies"):
            for name, version in sorted((spec.get(section) or {}).items()):
                if version[:1] in "^~*" or version in ("latest", ""):
                    errors.append(
                        f"package.json {section}.{name}: unpinned range {version!r}")
    dockerfile = root / "Dockerfile"
    if dockerfile.is_file():
        for line in dockerfile.read_text().splitlines():
            if line.startswith("FROM ") and "@sha256:" not in line:
                errors.append(f"Dockerfile not digest-pinned: {line.strip()}")
    pom = (root / "pom.xml").read_text() if (root / "pom.xml").is_file() else ""
    if "maven-enforcer-plugin" not in pom:
        errors.append("pom.xml: maven-enforcer-plugin missing")
    if not (root / "LICENSE").is_file():
        errors.append("root LICENSE missing")
    return errors, components

MAVEN_LINE = re.compile(
    r"^(?:\[INFO\]\s*)?\s*([\w.-]+):([\w.-]+):[\w.-]+:([\w.+-]+):"
    r"(\w+)(?:\s+--.*)?$")  # dependency:list lines carry [INFO]

def maven_components(path):
    components, seen = [], set()
    for line in Path(path).read_text(errors="ignore").splitlines():
        m = MAVEN_LINE.match(line)
        if not m:
            continue
        group, artifact, version, scope = m.groups()
        key = (group, artifact, version)
        if key in seen or group == "com.example":
            continue
        seen.add(key)
        components.append({
            "type": "library", "group": group, "name": artifact,
            "version": version, "scope": scope,
            "purl": f"pkg:maven/{group}/{artifact}@{version}"})
    return components

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("root", nargs="?", default=".")
    ap.add_argument("--sbom")
    ap.add_argument("--maven-list")
    a = ap.parse_args()
    root = Path(a.root)
    if not root.is_dir():
        print(f"BLOCKED root not found: {root}"); return 2
    errors, components = check(root)
    maven = maven_components(a.maven_list) if a.maven_list else []
    if a.sbom:
        Path(a.sbom).write_text(json.dumps(
            {"bomFormat": "CycloneDX", "specVersion": "1.5",
             "metadata": {"component": {"type": "application",
                                        "name": "flowable-spike"}},
             "components": components + maven}, indent=1))
        print(f"sbom: {len(components)} npm + {len(maven)} maven "
              f"components -> {a.sbom}")
    if errors:
        for e in errors[:50]:
            print("FAIL", e)
        print(f"supplychain-gate: FAIL {len(errors)} error(s), "
              f"{len(components)} components")
        return 1
    print(f"supplychain-gate: PASS {len(components)} locked npm "
          "components, licenses allowlisted, integrity present, "
          "exact pins, digest-pinned Dockerfile")
    return 0

if __name__ == "__main__":
    sys.exit(main())
