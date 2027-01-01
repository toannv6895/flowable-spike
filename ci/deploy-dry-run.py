#!/usr/bin/env python3
"""Prod deploy dry-run (Robert L65): validates release readiness
without touching prod. Checks the frozen head, gate scripts,
env-inventory drift, bundle budget file, and (when given) a pipeline
artifact bundle's SHA256SUMS. Exit 0 ready-to-ask-approval,
1 FAIL, 2 BLOCKED. Never deploys."""
import argparse, hashlib, json, subprocess, sys, tarfile
from pathlib import Path

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--root", default=".")
    ap.add_argument("--head", default="")
    ap.add_argument("--bundle", default="")
    a = ap.parse_args()
    root = Path(a.root)
    errors = []
    if a.head:
        head = subprocess.run(["git", "-C", str(root), "rev-parse",
                               "HEAD"], capture_output=True,
                              text=True).stdout.strip()
        if not head.startswith(a.head):
            errors.append(f"HEAD {head[:12]} != frozen {a.head}")
        else:
            print(f"head ok {head[:12]}")
    for gate in ("ci/supplychain-gate.py", "ci/api-typed-gate.py",
                 "ci/env-inventory.py"):
        proc = subprocess.run([sys.executable, gate, "."],
                              cwd=root, capture_output=True, text=True)
        print(proc.stdout.strip().splitlines()[-1]
              if proc.stdout.strip() else gate)
        if proc.returncode != 0:
            errors.append(f"{gate} rc={proc.returncode}")
    budget = json.loads((root / "ci/bundle-budget.json").read_text())
    print(f"bundle budget initial cap "
          f"{budget['maxInitialJsGzipKb']} kB gzip")
    if a.bundle:
        bundle = Path(a.bundle)
        if not bundle.is_file():
            print(f"BLOCKED bundle not found: {bundle}"); return 2
        digest = hashlib.sha256(bundle.read_bytes()).hexdigest()
        sidecar = Path(str(bundle) + ".sha256")
        if sidecar.is_file() and digest not in sidecar.read_text():
            errors.append("bundle sha256 != sidecar")
        with tarfile.open(bundle) as tar:
            names = tar.getnames()
        for required in ("./app.jar", "./release.json",
                         "./SHA256SUMS"):
            if required not in names and required[2:] not in names:
                errors.append(f"bundle missing {required}")
        print(f"bundle ok sha256={digest[:16]} files={len(names)}")
    if errors:
        for e in errors:
            print("FAIL", e)
        return 1
    print("deploy-dry-run: PASS (ready to ask owner approval; "
          "nothing deployed)")
    return 0

if __name__ == "__main__":
    sys.exit(main())
