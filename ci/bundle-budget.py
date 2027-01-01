#!/usr/bin/env python3
"""Frontend bundle budget gate (Robert L45).
Semantics fixed 2027-01-01 (T5): the old gate compared TOTAL JS of
all lazy chunks (measured 2386 kB gzip) against an entry-sized budget
(950 kB), so it was red on every real build and taught nothing.
Now three ratchets, all measured gzip:
  * initial JS: chunks referenced by dist/index.html (entry+preload)
    -- what a first load actually downloads;
  * single JS/CSS chunk ceiling;
  * total JS ceiling (all chunks) as a growth ratchet.
Budgets in ci/bundle-budget.json are ceilings at measured level +
headroom; tighten by reviewed diff, never raise silently.
Exit 0 PASS, 1 FAIL over budget, 2 BLOCKED (no dist)."""
import argparse, gzip, json, re, sys
from pathlib import Path

def measure(dist):
    rows = []
    for f in sorted(dist.rglob("*")):
        if f.is_file() and f.suffix in (".js", ".css"):
            rows.append((str(f.relative_to(dist)),
                         len(gzip.compress(f.read_bytes())) / 1024))
    return rows

def initial_js(dist, rows):
    index = dist / "index.html"
    if not index.is_file():
        return None
    refs = set(re.findall(r'(?:src|href)="/?(assets/[^"]+\.js)"',
                          index.read_text()))
    return sum(kb for name, kb in rows if name in refs), refs

def check(dist, budget):
    rows = measure(dist)
    errors = []
    total_js = sum(kb for n, kb in rows if n.endswith(".js"))
    for name, kb in rows:
        cap = (budget["maxSingleJsGzipKb"] if name.endswith(".js")
               else budget["maxSingleCssGzipKb"])
        if kb > cap:
            errors.append(f"{name}: {kb:.1f} kB gzip > single cap {cap} kB")
    total_cap = budget["maxTotalJsGzipKb"]
    if total_js > total_cap:
        errors.append(f"total JS {total_js:.1f} kB gzip > total cap {total_cap} kB")
    init = initial_js(dist, rows)
    if init is None:
        errors.append("dist/index.html missing: cannot measure initial JS")
        return rows, total_js, errors, 0.0
    init_kb, refs = init
    if not refs:
        errors.append("no JS chunk referenced by index.html")
    init_cap = budget["maxInitialJsGzipKb"]
    if init_kb > init_cap:
        errors.append(f"initial JS {init_kb:.1f} kB gzip > cap {init_cap} kB")
    return rows, total_js, errors, init_kb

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
    rows, total_js, errors, init_kb = check(dist, budget)
    for name, kb in sorted(rows, key=lambda r: -r[1])[:10]:
        print(f"  {kb:8.1f} kB gzip  {name}")
    print(f"initial JS gzip {init_kb:.1f} kB / cap {budget['maxInitialJsGzipKb']} kB")
    print(f"total JS gzip {total_js:.1f} kB / cap {budget['maxTotalJsGzipKb']} kB, {len(rows)} assets")
    if errors:
        for e in errors:
            print("FAIL", e)
        return 1
    print("bundle-budget: PASS")
    return 0

if __name__ == "__main__":
    sys.exit(main())
