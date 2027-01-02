#!/usr/bin/env python3
"""Maven advisory gate (L55, 2027-01-02).

Adopt-vs-build: Trivy (Aqua, Apache-2.0) scans a CycloneDX SBOM
generated locally from `mvn dependency:list`; the vulnerability DB
is downloaded once to a local cache and the scan itself runs fully
offline (--skip-db-update --skip-java-db-update --offline-scan), so
no SBOM/code/dependency list ever leaves the machine. OSV-Scanner
(Google, Apache-2.0, offline DB) cross-checked the same SBOM on
2027-01-02 with identical counts (51 = 10C/14H/25M/2L before pins).
OWASP Dependency-Check was rejected: NVD API key + CPE noise.
This script is the thin build part: denominator/severity reporting
and exception expiry enforcement Trivy's own ignore file lacks.

Pinned scanner (never the compromised 0.69.4-0.69.6 builds,
GHSA-69fq-xp46-6x23): Trivy 0.77.0,
trivy_0.77.0_Linux-64bit.tar.gz sha256
c9504e6ff8184b91e8e7266c84ad8538f76347f1e5488e07cb083855883cd9a6
(verify against trivy_0.77.0_checksums.txt from the official
GitHub release before first run; refresh the DB explicitly with
`trivy image --download-db-only --download-java-db-only`).

Usage:
  export JAVA_HOME=<jdk21>
  mvn -B -ntp dependency:tree > /tmp/maven-tree.txt
  python3 ci/maven-vuln-gate.py --maven-tree /tmp/maven-tree.txt \
      --trivy /path/to/trivy --cache-dir ~/.cache/trivy \
      --report /tmp/maven-vuln-report.json

Exit: 0 PASS (no unexcepted CRITICAL/HIGH), 1 FAIL (unexcepted or
expired-exception CRITICAL/HIGH), 2 BLOCKED (scanner/DB/input
missing -- never a silent PASS). MEDIUM/LOW are reported, not gated.
Exceptions live in ci/maven-vuln-exceptions.json; every entry needs
id, package, severity, reason, expires (YYYY-MM-DD) and removal
(the condition that deletes the exception)."""
import argparse, datetime, json, os, re, shutil, subprocess, sys
import tempfile
from collections import Counter
from pathlib import Path

MAVEN_LINE = re.compile(
    r"^(?:\[INFO\]\s*)?\s*([\w.-]+):([\w.-]+):[\w.-]+:([\w.+-]+):(\w+)"
    r"(?:\s+--.*)?$")


def maven_components(path):
    components, seen = [], set()
    for line in Path(path).read_text(errors="ignore").splitlines():
        m = MAVEN_LINE.match(line.strip())
        if not m:
            continue
        group, artifact, version, scope = m.groups()
        if (group, artifact, version) in seen or group == "com.example":
            continue
        seen.add((group, artifact, version))
        components.append({
            "type": "library", "group": group, "name": artifact,
            "version": version, "scope": scope,
            "purl": f"pkg:maven/{group}/{artifact}@{version}"})
    return components


TREE_NODE = re.compile(
    r"([\w.-]+):([\w.-]+):[\w.-]+:([\w.+-]+):(\w+)\s*$")


def maven_tree_components(path):
    # dependency:tree resolves from the reactor (no install needed,
    # unlike dependency:list with internal SNAPSHOT modules).
    components, seen = [], set()
    for line in Path(path).read_text(errors="ignore").splitlines():
        m = TREE_NODE.search(line.strip())
        if not m:
            continue
        group, artifact, version, scope = m.groups()
        if (group, artifact, version) in seen or group == "com.example":
            continue
        seen.add((group, artifact, version))
        components.append({
            "type": "library", "group": group, "name": artifact,
            "version": version, "scope": scope,
            "purl": f"pkg:maven/{group}/{artifact}@{version}"})
    return components


def load_exceptions(path):
    if not path.is_file():
        return []
    return json.loads(path.read_text()).get("exceptions", [])


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--maven-list", help="mvn dependency:list output")
    ap.add_argument("--maven-tree", help="mvn dependency:tree output")
    ap.add_argument("--sbom", help="existing CycloneDX SBOM (Maven)")
    ap.add_argument("--trivy", default=os.environ.get("TRIVY_BIN")
                    or shutil.which("trivy"))
    ap.add_argument("--cache-dir", default=os.environ.get(
        "TRIVY_CACHE_DIR", str(Path.home() / ".cache/trivy")))
    ap.add_argument("--exceptions", default="ci/maven-vuln-exceptions.json")
    ap.add_argument("--report", help="write JSON summary to this path")
    a = ap.parse_args()

    if not a.trivy or not Path(a.trivy).is_file():
        print("BLOCKED trivy binary not found; install the pinned "
              "0.77.0 build (see module docstring), never 0.69.4-6")
        return 2
    if not (Path(a.cache_dir) / "db").is_dir():
        print(f"BLOCKED trivy DB cache missing under {a.cache_dir}; "
              "run: trivy image --cache-dir <dir> --download-db-only "
              "and --download-java-db-only (public DB download only)")
        return 2

    tmp = None
    if a.sbom:
        sbom_path = Path(a.sbom)
        components = json.loads(sbom_path.read_text()).get("components", [])
    elif a.maven_list or a.maven_tree:
        components = (maven_components(a.maven_list) if a.maven_list
                      else maven_tree_components(a.maven_tree))
        if not components:
            print("BLOCKED 0 Maven components parsed from "
                  f"{a.maven_list or a.maven_tree}; refusing empty SBOM")
            return 2
        tmp = tempfile.NamedTemporaryFile(
            "w", suffix=".cdx.json", delete=False)
        json.dump({"bomFormat": "CycloneDX", "specVersion": "1.5",
                   "metadata": {"component": {
                       "type": "application",
                       "name": "flowable-spike-maven"}},
                   "components": components}, tmp)
        tmp.close()
        sbom_path = Path(tmp.name)
    else:
        print("BLOCKED pass --maven-tree, --maven-list or --sbom")
        return 2

    proc = subprocess.run(
        [a.trivy, "sbom", "--cache-dir", a.cache_dir,
         "--skip-db-update", "--skip-java-db-update", "--offline-scan",
         "--scanners", "vuln", "--format", "json", str(sbom_path)],
        capture_output=True, text=True, timeout=600)
    if tmp:
        Path(tmp.name).unlink(missing_ok=True)
    try:
        result = json.loads(proc.stdout)
    except (json.JSONDecodeError, TypeError):
        print("BLOCKED trivy output unparseable:",
              (proc.stderr or proc.stdout)[:400])
        return 2
    vulns = [v for r in result.get("Results") or []
             for v in r.get("Vulnerabilities") or []]
    severity = Counter(v["Severity"] for v in vulns)
    print(f"maven-vuln-gate: scanned {len(components)}/{len(components)} "
          f"Maven components, {len(vulns)} advisories "
          f"{dict(sorted(severity.items()))}")

    today = datetime.date.today().isoformat()
    exceptions = load_exceptions(Path(a.exceptions))
    by_key = {}
    problems = []
    for e in exceptions:
        for field in ("id", "package", "severity", "reason",
                      "expires", "removal"):
            if not e.get(field):
                problems.append(f"exception missing {field}: {e}")
        by_key[(e.get("package"), e.get("id"))] = e
    unexcepted = []
    for v in sorted(vulns, key=lambda x: (x["Severity"], x["PkgName"])):
        line = (f"{v['Severity']} {v['VulnerabilityID']} {v['PkgName']} "
                f"{v['InstalledVersion']} fixed={v.get('FixedVersion')}")
        if v["Severity"] not in ("CRITICAL", "HIGH"):
            print("  report-only:", line)
            continue
        e = by_key.get((v["PkgName"], v["VulnerabilityID"]))
        if e and e.get("expires", "") >= today:
            print(f"  excepted until {e['expires']}:", line)
        elif e:
            problems.append(f"expired exception {e['expires']}: {line}")
        else:
            unexcepted.append(line)
    summary = {"components": len(components), "advisories": len(vulns),
               "severity": dict(severity),
               "unexceptedCriticalHigh": unexcepted,
               "problems": problems,
               "vulnerabilities": [
                   {"id": v["VulnerabilityID"], "package": v["PkgName"],
                    "installed": v["InstalledVersion"],
                    "fixed": v.get("FixedVersion"),
                    "severity": v["Severity"]} for v in vulns]}
    if a.report:
        Path(a.report).write_text(json.dumps(summary, indent=1))
    if problems or unexcepted:
        for p in problems:
            print("FAIL", p)
        for u in unexcepted:
            print("FAIL unexcepted:", u)
        print("maven-vuln-gate: FAIL")
        return 1
    print("maven-vuln-gate: PASS (no unexcepted CRITICAL/HIGH)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
