#!/usr/bin/env python3
"""Local supply-chain gate (Robert L55/L56/L57 ratchet).

No GitHub CI / paid scanning (owner decision): this runs locally and
in ci/pipeline.sh on EC2. Fail-closed checks that need no network:
  * frontend/package-lock.json exists, lockfileVersion >= 3
  * every locked npm package carries a license in the allowlist and
    an integrity hash (provenance of the lock entry)
  * root pom.xml keeps the Maven enforcer plugin (transitive drift
    guard floor) and a root LICENSE file exists
  * --sbom PATH writes a CycloneDX-shaped inventory of the locked
    npm components (name/version/license/purl)
Maven transitive locking + vulnerability scanning + artifact
signing remain decision-blocked (tooling/cost choice); this gate is
the ratchet floor, not a claim those are done.
Exit: 0 PASS, 1 FAIL, 2 BLOCKED (missing input).
"""
import argparse, json, sys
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
    pom = (root / "pom.xml").read_text() if (root / "pom.xml").is_file() else ""
    if "maven-enforcer-plugin" not in pom:
        errors.append("pom.xml: maven-enforcer-plugin missing")
    if not (root / "LICENSE").is_file():
        errors.append("root LICENSE missing")
    return errors, components

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("root", nargs="?", default=".")
    ap.add_argument("--sbom")
    a = ap.parse_args()
    root = Path(a.root)
    if not root.is_dir():
        print(f"BLOCKED root not found: {root}"); return 2
    errors, components = check(root)
    if a.sbom:
        Path(a.sbom).write_text(json.dumps(
            {"bomFormat": "CycloneDX", "specVersion": "1.5",
             "components": components}, indent=1))
        print(f"sbom: {len(components)} npm components -> {a.sbom}")
    if errors:
        for e in errors[:50]:
            print("FAIL", e)
        print(f"supplychain-gate: FAIL {len(errors)} error(s), "
              f"{len(components)} components")
        return 1
    print(f"supplychain-gate: PASS {len(components)} locked npm "
          "components, licenses allowlisted, integrity present")
    return 0

if __name__ == "__main__":
    sys.exit(main())
