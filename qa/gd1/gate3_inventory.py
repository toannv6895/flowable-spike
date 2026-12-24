#!/usr/bin/env python3
"""Gate3: inventory endpoint tĩnh hai cây (cũ refactor / mới core-generic).

Parse @RequestMapping/@GetMapping... + hằng ApiPaths trong modules/**/src/main.
Không thay differential HTTP; cho biết phạm vi chạm: endpoint thêm/bớt/đổi
đường dẫn, và đếm tổng để đối chiếu tuyên bố 565 endpoint nền.
Chạy: python3 gate3_inventory.py <tree_old> <tree_new>
"""
import json
import pathlib
import re
import sys

MAPPING = re.compile(
    r"@(Get|Post|Put|Delete|Patch|Request)Mapping\s*(?:\(([^)]*)\))?")
CONST = re.compile(r'String\s+(\w+)\s*=\s*"([^"]*)"')


def endpoints(root):
    root = pathlib.Path(root)
    consts = {}
    for path in root.glob("modules/**/src/main/java/**/ApiPaths.java"):
        pkg = re.search(r"package\s+([\w.]+);", path.read_text(errors="ignore"))
        vals = dict(CONST.findall(path.read_text(errors="ignore")))
        if pkg:
            consts[pkg.group(1)] = vals
    found = []
    for path in root.glob("modules/**/src/main/java/**/*.java"):
        text = path.read_text(errors="ignore")
        if "@RestController" not in text and "@Controller" not in text:
            continue
        pkg_m = re.search(r"package\s+([\w.]+);", text)
        pkg = pkg_m.group(1) if pkg_m else ""
        # ApiPaths cùng package hoặc import
        local = dict(consts.get(pkg, {}))
        for imp in re.findall(r"import\s+([\w.]+)\.ApiPaths;", text):
            local.update(consts.get(imp, {}))
        base = ""
        class_m = re.search(
            r"@RequestMapping\s*\(([^)]*)\)\s*(?:public\s+)?(?:final\s+)?class",
            text, re.S)
        def resolve(arg):
            if not arg:
                return ""
            arg = arg.strip()
            m = re.search(r'"([^"]*)"', arg)
            if m:
                return m.group(1)
            m = re.search(r"(?:ApiPaths\.)?(\w+)", arg)
            if m and m.group(1) in local:
                return local[m.group(1)]
            return "<unresolved:" + arg[:40] + ">"
        if class_m:
            base = resolve(class_m.group(1))
        # bỏ annotation cấp class khỏi danh sách method
        body = text[class_m.end():] if class_m else text
        for verb, arg in MAPPING.findall(body):
            if verb == "Request":
                continue
            path_arg = ""
            if arg:
                vm = re.search(r"(?:value|path)\s*=\s*([^,)]+)", arg)
                path_arg = vm.group(1) if vm else arg.split(",")[0]
            full = base + resolve(path_arg)
            found.append(f"{verb.upper()} {full}")
    return sorted(found)


def main():
    old, new = endpoints(sys.argv[1]), endpoints(sys.argv[2])
    from collections import Counter
    co, cn = Counter(old), Counter(new)
    added = sorted((cn - co).elements())
    removed = sorted((co - cn).elements())
    report = {
        "old_total": len(old), "new_total": len(new),
        "old_unique": len(co), "new_unique": len(cn),
        "added": added, "removed": removed,
        "touched_scope_added": [e for e in added if "/api/records" in e
                                or "/api/data-objects" in e
                                or "/api/data-dictionary" in e
                                or "/api/master-data" in e],
        "duplicates_new": sorted(k for k, v in cn.items() if v > 1),
        "duplicates_old": sorted(k for k, v in co.items() if v > 1),
    }
    print(json.dumps(report, ensure_ascii=False, indent=1))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
