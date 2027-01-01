#!/usr/bin/env python3
"""Vulnerability + update gate (Robert L55, T5 2027-01-01).
Adopt-vs-build: Syft/Grype/CycloneDX CLI would need new binaries on
every dev box (Apache-2.0, good tools) -- deferred as an owner
tooling choice; this gate uses what the repo already pins:
  * npm audit --json on the locked frontend tree (registry advisory
    DB; needs network, BLOCKED exit 2 when unreachable, never a
    silent PASS);
  * fails on high/critical advisories, reports moderate/low;
  * update check: npm outdated --json summarised (major updates
    listed for the update gate review; not auto-applied).
Maven side: SBOM carries every resolved artifact (supplychain-gate
--maven-list); a Maven advisory scan needs OWASP dependency-check or
Grype -- recorded in docs/supplychain-decisions.md, not faked here.
Exit 0 PASS, 1 FAIL (high/critical), 2 BLOCKED."""
import argparse, json, subprocess, sys
from pathlib import Path

def run_json(cmd, cwd):
    proc = subprocess.run(cmd, cwd=cwd, capture_output=True, text=True,
                          timeout=300)
    try:
        return json.loads(proc.stdout or "{}"), proc
    except json.JSONDecodeError:
        return None, proc

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("root", nargs="?", default=".")
    ap.add_argument("--report", help="write JSON report to this path")
    a = ap.parse_args()
    frontend = Path(a.root) / "frontend"
    if not (frontend / "package-lock.json").is_file():
        print("BLOCKED frontend/package-lock.json missing"); return 2
    audit, proc = run_json(["npm", "audit", "--json"], frontend)
    if audit is None or "metadata" not in audit:
        print("BLOCKED npm audit unreachable/unparseable:",
              (proc.stderr or proc.stdout)[:300]); return 2
    vulns = audit["metadata"]["vulnerabilities"]
    print(f"npm audit: {vulns}")
    outdated, _ = run_json(["npm", "outdated", "--json"], frontend)
    outdated = outdated or {}
    majors = {k: v for k, v in outdated.items()
              if str(v.get("current", "")).split(".")[0]
              != str(v.get("latest", "")).split(".")[0]}
    print(f"npm outdated: {len(outdated)} packages, "
          f"{len(majors)} major updates available: {sorted(majors)}")
    if a.report:
        Path(a.report).write_text(json.dumps(
            {"npmAuditVulnerabilities": vulns,
             "npmOutdated": outdated}, indent=1))
    # Prod tree must be clean; dev high/critical needs an unexpired
    # exception in ci/vuln-exceptions.json (never a silent pass).
    prod, _ = run_json(["npm", "audit", "--omit=dev", "--json"], frontend)
    prod_vulns = (prod or {}).get("metadata", {}).get("vulnerabilities", {})
    print(f"npm audit --omit=dev: {prod_vulns}")
    if prod_vulns.get("high", 0) + prod_vulns.get("critical", 0):
        print("FAIL high/critical advisories in PROD dependencies")
        return 1
    import datetime
    exc_path = Path(a.root) / "ci/vuln-exceptions.json"
    exceptions = {}
    if exc_path.is_file():
        for e in json.loads(exc_path.read_text()).get("exceptions", []):
            exceptions[e["package"]] = e
    today = datetime.date.today().isoformat()
    unexcepted = []
    for name, v in (audit.get("vulnerabilities") or {}).items():
        if v.get("severity") in ("high", "critical"):
            e = exceptions.get(name)
            if not e or e.get("expires", "") < today:
                unexcepted.append(name)
            else:
                print(f"excepted dev advisory: {name} until {e['expires']}")
    if unexcepted:
        print(f"FAIL unexcepted/expired high/critical: {unexcepted}")
        return 1
    print("vuln-scan: PASS (prod clean; dev high/critical excepted)")
    return 0

if __name__ == "__main__":
    sys.exit(main())
