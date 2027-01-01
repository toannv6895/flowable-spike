#!/usr/bin/env python3
"""API typed-contract ratchet (Robert L40).
Counts @RequestBody endpoints by body type. Untyped = JsonNode/Map/
Object/String bodies (no schema, unknown fields cannot be rejected).
Typed DTOs are protected by spring.jackson fail-on-unknown-properties.
Ratchet: untyped count may only shrink vs ci/api-typed-baseline.json;
raising the baseline is a reviewed diff, never a flag.
Exit 0 PASS, 1 FAIL, 2 BLOCKED."""
import json, re, sys
from pathlib import Path
UNTYPED = {"JsonNode", "Map", "Object", "String"}
PAT = re.compile(r"@RequestBody(?:\([^)]*\))?\s+([A-Za-z0-9_.]+)")
def scan(root):
    total = untyped = 0; offenders = []
    for base in ("modules", "app"):
        for f in sorted((root / base).rglob("*.java")):
            if "/src/test/" in str(f): continue
            for m in PAT.finditer(f.read_text(errors="ignore")):
                total += 1
                simple = m.group(1).split(".")[-1]
                if simple in UNTYPED:
                    untyped += 1
                    offenders.append(f"{f.relative_to(root)}:{simple}")
    return total, untyped, offenders
def main():
    root = Path(sys.argv[1] if len(sys.argv) > 1 else ".")
    baseline = json.loads((root / "ci/api-typed-baseline.json").read_text())
    total, untyped, offenders = scan(root)
    pct = (100.0 * untyped / total) if total else 0.0
    cap = baseline.get("maxUntyped")
    print(f"api-typed: {total} @RequestBody, {untyped} untyped ({pct:.1f}%), baseline max {cap}")
    if untyped > baseline["maxUntyped"]:
        for o in offenders: print("UNTYPED", o)
        print("FAIL untyped API bodies grew; add a typed DTO or lower via reviewed baseline diff")
        return 1
    print("api-typed-gate: PASS")
    return 0
if __name__ == "__main__":
    sys.exit(main())
