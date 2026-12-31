#!/usr/bin/env python3
"""Frontend bundle budget gate (Robert L45 ratchet).

Measures gzip size of built JS/CSS assets and fails over budget.
Budget is a ratchet ceiling (entry was ~843 kB gzip at audit time);
tightening it is a product decision, raising it must be a reviewed
diff to ci/bundle-budget.json, never a silent flag.
Exit: 0 PASS, 1 FAIL over budget, 2 BLOCKED (no dist).
"""
import argparse, gzip, json, sys
from pathlib import Path

def measure(dist):
    rows = []
    for f in sorted(dist.rglob("*")):
        if f.is_file() and f.suffix in (".js", ".css"):
            rows.append((str(f.relative_to(dist)),
                         len(gzip.compress(f.read_bytes())) / 1024))
    return rows

def check(dist, budget):
    rows = measure(dist)
    errors = []
    total_js = sum(kb for n, kb in rows if n.endswith(".js"))
    for name, kb in rows:
        cap = (budget["maxSingleJsGzipKb"] if name.endswith(".js")
               else budget["maxSingleCssGzipKb"])
        if kb > cap:
            errors.append(f"{name}: {kb:.1f} kB gzip > {cap} kB")
    if total_js > budget["maxTotalJsGzipKb"]:
        errors.append(f"total JS {total_js:.1f} kB gzip > "
                      f"{budget['maxTotalJsGzipKb']} kB")
    return rows, total_js, errors

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("dist", nargs="?", default="frontend/dist")
    ap.add_argument("--budget", default="ci/bundle-budget.json")
    a = ap.parse_args()
    dist = Path(a.dist)
    if not dist.is_dir():
        print(f"BLOCKED dist not found: {dist} (build frontend first)")
        return 2
    budget = json.loads(Path(a.budget).read_text())
    rows, total_js, errors = check(dist, budget)
    for name, kb in sorted(rows, key=lambda r: -r[1])[:10]:
        print(f"  {kb:8.1f} kB gzip  {name}")
    print(f"total JS gzip {total_js:.1f} kB / budget "
          f"{budget['maxTotalJsGzipKb']} kB, {len(rows)} assets")
    if errors:
        for e in errors:
            print("FAIL", e)
        return 1
    print("bundle-budget: PASS")
    return 0

if __name__ == "__main__":
    sys.exit(main())
