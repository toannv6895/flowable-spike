#!/usr/bin/env python3
"""Quality/architecture ratchet (Robert T6: L46-L50,L52,L54,L67,L72-L74,L77,L81-L84).

Freezes today's measured debt as a ceiling/floor: a change may
improve a metric freely, but worsening (new zero-test module, god
file growth, new raw fetch site, unbounded executor, literal
baseline growth, lost round-trip/axe coverage, new hand-rolled
cache without TTL, broken README link, sample data enabled in
prod) fails closed. This is a ratchet floor, not a claim that the
underlying L findings are closed; residuals live in the ledger.
Usage: quality-ratchet.py [root] [--write-baseline]
"""
import json, re, sys
from pathlib import Path

BASELINE = "ci/quality-ratchet-baseline.json"

def read(p):
    return p.read_text(errors="ignore")

def metrics(root: Path) -> dict:
    modules = sorted(
        str(d.relative_to(root))
        for tier in ("kernel", "core", "platform", "surface")
        for d in (root / "modules" / tier).glob("*")
        if (d / "src/main").is_dir())
    zero_test = [m for m in modules
                 if not list((root / m).glob("src/test/**/*.java"))]
    god = {}
    for pat in ("modules/**/*.java", "app/**/*.java",
                "frontend/src/**/*.tsx", "frontend/src/**/*.ts"):
        for p in root.glob(pat):
            if "/test/" in str(p) or ".test." in p.name or "target" in p.parts:
                continue
            n = read(p).count("\n") + 1
            if n > 3000:
                god[str(p.relative_to(root))] = n
    def import_pkgs(base):
        pkgs = set()
        for p in base.rglob("*.java"):
            if "/test/" in str(p):
                continue
            pkgs.update(re.findall(r"import com\.example\.spike\.(\w+)\.", read(p)))
        return pkgs
    design_fanout = len(import_pkgs(root / "modules/surface/design/src/main/java")) \
        if (root / "modules/surface/design").exists() else 0
    edges = set()
    plat = root / "modules/platform"
    if plat.exists():
        for mod in plat.glob("*"):
            for p in mod.rglob("*.java"):
                if "/test/" in str(p):
                    continue
                for dst in re.findall(r"import com\.example\.spike\.(\w+)\.", read(p)):
                    if dst != mod.name:
                        edges.add((mod.name, dst))
    raw_fetch = []
    fe = root / "frontend/src"
    if fe.exists():
        for p in sorted(list(fe.rglob("*.ts")) + list(fe.rglob("*.tsx"))):
            if p.name == "http.ts" or ".test." in p.name or ".stories." in p.name:
                continue
            if re.search(r"(?<![\w.])fetch\(", read(p)):
                raw_fetch.append(str(p.relative_to(root)))
    java_main = [p for p in root.glob("modules/**/*.java")
                 if "/test/" not in str(p) and "target" not in p.parts]
    unbounded = sum(len(re.findall(
        r"newSingleThreadExecutor|newCachedThreadPool|newFixedThreadPool|"
        r"new LinkedBlockingQueue<>\(\)", read(p))) for p in java_main)
    findall = sum(read(p).count(".findAll()") for p in java_main)
    migrations = list(root.glob("app/src/main/resources/db/migration/*.sql"))
    tenant_idx = sum(len(re.findall(r"(?i)create (unique )?index[^;]*tenant",
                                    read(p))) for p in migrations)
    roundtrip = 0
    for p in list(root.glob("modules/**/src/test/**/*.java")) + \
            list(root.glob("app/src/test/**/*.java")) + \
            (list(fe.rglob("*.test.ts*")) if fe.exists() else []):
        if re.search(r"(?i)round.?trip", read(p)):
            roundtrip += 1
    stories = list(fe.rglob("*.stories.tsx")) if fe.exists() else []
    exemptions = []
    ex = fe / "stories/axe-exemptions.json"
    if ex.exists():
        exemptions = json.loads(read(ex))
    coverage = 0
    cov = fe / "stories/coverage.ts"
    if cov.exists():
        block = re.search(r"ELEMENT_STORY_COVERAGE[^=]*=\s*\[(.*?)\];",
                          read(cov), re.S)
        if block:
            coverage = len(re.findall(r"'[a-zA-Z]+'", block.group(1)))
    literal_total = 0
    lit = fe / "i18n/literalBaseline.json"
    if lit.exists():
        literal_total = sum(json.loads(read(lit)).values())
    caches, caches_no_ttl = [], []
    for p in java_main:
        text = read(p)
        if re.search(r"ConcurrentHashMap<[^>]*>\s*\n?\s*cache|Map<[^>]*>\s+cache\s*=\s*new ConcurrentHashMap", text):
            rel = str(p.relative_to(root)); caches.append(rel)
            if not re.search(r"(?i)expir|ttl", text):
                caches_no_ttl.append(rel)
    broken = []
    readme = root / "README.md"
    if readme.exists():
        for link in re.findall(r"`((?:docs|ci)/[^`\s]+)`", read(readme)):
            if not (root / link).exists():
                broken.append(link)
    prod = root / "app/src/main/resources/application-prod.properties"
    sample_off = prod.exists() and "spike.sample.enabled=false" in read(prod)
    return {
        "modules_total": len(modules),
        "platform_modules": sum(1 for m in modules if "/platform/" in m),
        "zero_test_modules": zero_test,
        "god_files": god,
        "design_fanout": design_fanout,
        "platform_edges": len(edges),
        "raw_fetch_files": raw_fetch,
        "unbounded_executors": unbounded,
        "findall_sites": findall,
        "tenant_index_creates": tenant_idx,
        "roundtrip_test_files": roundtrip,
        "axe_story_files": len(stories),
        "axe_exemptions": len(exemptions),
        "story_coverage_elements": coverage,
        "literal_baseline_total": literal_total,
        "handrolled_caches": sorted(caches),
        "caches_without_ttl": sorted(caches_no_ttl),
        "readme_broken_links": broken,
        "sample_disabled_in_prod": sample_off,
    }

CAPS = ["modules_total", "platform_modules", "design_fanout", "platform_edges",
        "unbounded_executors", "findall_sites", "axe_exemptions",
        "literal_baseline_total"]
FLOORS = ["tenant_index_creates", "roundtrip_test_files", "axe_story_files",
          "story_coverage_elements"]

def check(root: Path, base: dict) -> list:
    m = metrics(root); errors = []
    for k in CAPS:
        if m[k] > base[k]:
            errors.append(f"{k} {m[k]} > baseline {base[k]}")
    for k in FLOORS:
        if m[k] < base[k]:
            errors.append(f"{k} {m[k]} < baseline {base[k]}")
    for mod in m["zero_test_modules"]:
        if mod not in base["zero_test_modules"]:
            errors.append(f"new zero-test module {mod}")
    for path, lines in m["god_files"].items():
        if path not in base["god_files"]:
            errors.append(f"new god file {path} {lines} lines")
        elif lines > base["god_files"][path]:
            errors.append(f"god file grew {path} {lines} > {base['god_files'][path]}")
    for f in m["raw_fetch_files"]:
        if f not in base["raw_fetch_files"]:
            errors.append(f"new raw fetch site {f} (use fetchWithTimeout)")
    for c in m["handrolled_caches"]:
        if c not in base["handrolled_caches"]:
            errors.append(f"new hand-rolled cache {c} (coherence contract L52)")
    if m["caches_without_ttl"]:
        errors.append(f"caches without TTL/expiry: {m['caches_without_ttl']}")
    if m["readme_broken_links"]:
        errors.append(f"README broken links: {m['readme_broken_links']}")
    if not m["sample_disabled_in_prod"]:
        errors.append("sample data not disabled in prod properties (L50)")
    return errors

if __name__ == "__main__":
    root = Path(sys.argv[1]) if len(sys.argv) > 1 and not sys.argv[1].startswith("--") else Path(".")
    if "--write-baseline" in sys.argv:
        (root / BASELINE).write_text(json.dumps(metrics(root), indent=1, sort_keys=True) + "\n")
        print("baseline written", root / BASELINE); sys.exit(0)
    base = json.loads((root / BASELINE).read_text())
    errors = check(root, base)
    m = metrics(root)
    print("quality-ratchet metrics:", json.dumps(
        {k: (len(v) if isinstance(v, (list, dict)) else v) for k, v in m.items()},
        sort_keys=True))
    if errors:
        print("quality-ratchet FAIL:"); [print(" -", e) for e in errors]; sys.exit(1)
    print("quality-ratchet PASS")
