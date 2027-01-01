#!/usr/bin/env python3
"""Env inventory generator + drift gate (Robert L61).
Scans app/src/main/resources/application*.properties for placeholders and compares with the table in
docs/config-and-secrets-runbook.md. --write regenerates the table
between the ENV-INVENTORY markers; default mode fails on drift so a
new env var cannot land undocumented. Exit 0/1/2."""
import re, sys
from pathlib import Path
PLACEHOLDER = re.compile(r"\$\{([A-Z][A-Z0-9_]*)(?::([^}]*))?\}")
BEGIN = "<!-- ENV-INVENTORY:BEGIN -->"
END = "<!-- ENV-INVENTORY:END -->"
def scan(root):
    rows = {}
    for f in sorted((root / "app/src/main/resources").glob("application*.properties")):
        for line in f.read_text(errors="ignore").splitlines():
            if line.strip().startswith("#") or "=" not in line: continue
            prop, _, value = line.partition("=")
            for env, default in PLACEHOLDER.findall(value):
                rows.setdefault(env, (prop.strip(), default))
    return rows
def render(rows):
    out = ["| Env var | Property | Requirement |", "|---|---|---"]
    for env in sorted(rows):
        prop, default = rows[env]
        req = "required (no default)" if default == "" and env not in () else f"default: {default or chr(39)+chr(39)}"
        if default == "": req = "default: empty"
        out.append(f"| {env} | {prop} | {req} |")
    return chr(10).join(out)
def main():
    root = Path("."); write = "--write" in sys.argv
    rows = scan(root)
    doc = root / "docs/config-and-secrets-runbook.md"
    text = doc.read_text()
    if BEGIN not in text or END not in text:
        print("BLOCKED inventory markers missing in runbook"); return 2
    head, rest = text.split(BEGIN, 1); _, tail = rest.split(END, 1)
    new = head + BEGIN + chr(10) + render(rows) + chr(10) + END + tail
    if write:
        doc.write_text(new); print(f"env-inventory: wrote {len(rows)} env vars"); return 0
    if new != text:
        print(f"FAIL env inventory drift: {len(rows)} env vars in properties; run ci/env-inventory.py --write and review")
        return 1
    print(f"env-inventory: PASS {len(rows)} env vars documented")
    return 0
if __name__ == "__main__":
    sys.exit(main())
