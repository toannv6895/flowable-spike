#!/usr/bin/env python3
"""QA F / E3+E5: differential qf85ii + trích biểu thức thật (P2.6) + đếm bẩn tĩnh (P5.1 phần fixture).

Hai chế độ:
  static (chạy ngay, không server): kiểm kê fixture qf85ii 25 model,
    trích mọi biểu thức form/page, phân loại cú pháp (tổng hợp dòng con,
    so sánh lỏng tiềm ẩn, null), đếm dữ liệu mẫu lệch kiểu theo định nghĩa.
  http: phát cùng một danh sách request (JSONL {method,path,body,actor})
    vào QA_BASE_OLD và QA_BASE_NEW, chuẩn hoá trường biến động
    (id/uuid/timestamp) rồi diff trạng thái + body. Phân kỳ ngoài bảng
    P3.2 đã duyệt = FAIL; bảng phân kỳ nằm ở gd1-qaF.md §5.

Chạy: python3 differential_qf85ii.py static [--fixture DIR]
      QA_BASE_OLD=... QA_BASE_NEW=... python3 differential_qf85ii.py http requests.jsonl
"""
import collections
import json
import os
import pathlib
import re
import sys
import urllib.error
import urllib.request

DEFAULT_FIXTURE = (pathlib.Path.home() / "workspace/goals"
                   / "flowable-enterprise-full-parity-reimplementation/files"
                   / "flowable-parity/test-flowable-qf85ii")
EXPR_KEYS = {"expression", "computed", "computedExpression", "condition",
             "visibleWhen", "requiredWhen", "defaultExpression", "formula"}


def walk(node, path=""):
    if isinstance(node, dict):
        for k, v in node.items():
            if k in EXPR_KEYS and isinstance(v, str) and v.strip():
                yield f"{path}.{k}", v
            yield from walk(v, f"{path}.{k}")
    elif isinstance(node, list):
        for i, v in enumerate(node):
            yield from walk(v, f"{path}[{i}]")


def classify(expr):
    tags = []
    if re.search(r"\b(sum|avg|count|min|max)\s*\(", expr):
        tags.append("aggregate")
    if "==" in expr or "!=" in expr:
        tags.append("equality-strictness-risk")
    if re.search(r"[<>]=?", expr):
        tags.append("ordering")
    if "null" in expr or "coalesce" in expr:
        tags.append("null")
    if re.search(r"\bround\s*\(", expr):
        tags.append("round")
    if "$" in expr:
        tags.append("context")
    return tags or ["plain"]


def static(fixture):
    files = sorted(fixture.glob("*.json"))
    models, expressions = 0, []
    for path in files:
        data = json.loads(path.read_text())
        if path.name.startswith(("02-", "03-")):
            models += len(data)
        elif path.name[0].isdigit() and not path.name.startswith("13-"):
            models += 1
        for where, expr in walk(data):
            expressions.append({"file": path.name, "where": where,
                                "expression": expr, "tags": classify(expr)})
    sample = json.loads((fixture / "13-sample-data.json").read_text())
    definitions = json.loads((fixture / "02-data-objects.json").read_text())
    dictionary = json.loads((fixture / "01-data-dictionary.json").read_text())
    types = {t["name"]: t for t in dictionary.get("types", [])}
    dirty = collections.Counter()
    for definition in definitions:
        rows = sample.get(definition["key"], [])
        fields = {f["name"]: f for f in
                  types.get(definition.get("typeName"), {}).get("fields", [])}
        for row in rows if isinstance(rows, list) else []:
            for name, value in row.items():
                if name not in fields:
                    dirty["unknown_field"] += 1
                elif fields[name].get("typeRef") in ("decimal", "number", "integer") \
                        and isinstance(value, str):
                    dirty["number_as_string"] += 1
            for name, f in fields.items():
                if f.get("required") and row.get(name) in (None, ""):
                    dirty["missing_required"] += 1
    report = {
        "fixture_files": [p.name for p in files],
        "models_counted": models,
        "expressions": len(expressions),
        "expression_tags": dict(collections.Counter(
            t for e in expressions for t in e["tags"])),
        "sample_rows": {k: len(v) if isinstance(v, list) else 1
                        for k, v in sample.items()},
        "sample_dirty_static": dict(dirty),
        "expression_list": expressions,
    }
    print(json.dumps(report, ensure_ascii=False, indent=1))
    return 0


VOLATILE = re.compile(r"^(id|.*[Ii]d|createdAt|updatedAt|.*_at|version|rowVersion)$")
UUID_RE = re.compile(r"[0-9a-f]{8}-[0-9a-f-]{27,}")


def normalize(node):
    if isinstance(node, dict):
        return {k: ("<volatile>" if VOLATILE.match(k) else normalize(v))
                for k, v in sorted(node.items())}
    if isinstance(node, list):
        return [normalize(v) for v in node]
    if isinstance(node, str):
        return UUID_RE.sub("<uuid>", node)
    return node


def call(base, req):
    headers = {"Content-Type": "application/json",
               "X-User": req.get("actor", {}).get("user", "qa-admin"),
               "X-Tenant": req.get("actor", {}).get("tenant", "qa-diff"),
               "X-Groups": ",".join(req.get("actor", {}).get("groups", ["admin"]))}
    request = urllib.request.Request(
        base.rstrip("/") + req["path"], method=req["method"], headers=headers,
        data=json.dumps(req["body"]).encode() if req.get("body") is not None else None)
    try:
        with urllib.request.urlopen(request, timeout=30) as resp:
            return resp.status, json.loads(resp.read() or b"{}")
    except urllib.error.HTTPError as e:
        try:
            return e.code, json.loads(e.read() or b"{}")
        except json.JSONDecodeError:
            return e.code, {}
    except OSError as e:
        return 0, {"error": str(e)}


def http(requests_path):
    old, new = os.environ.get("QA_BASE_OLD"), os.environ.get("QA_BASE_NEW")
    if not old or not new:
        print(json.dumps({"verdict": "BLOCKED",
                          "reason": "thiếu QA_BASE_OLD/QA_BASE_NEW"}))
        return 2
    diffs = []
    for line in pathlib.Path(requests_path).read_text().splitlines():
        if not line.strip():
            continue
        req = json.loads(line)
        so, bo = call(old, req)
        sn, bn = call(new, req)
        if so != sn or normalize(bo) != normalize(bn):
            diffs.append({"request": req, "old_status": so, "new_status": sn,
                          "old": normalize(bo), "new": normalize(bn)})
    print(json.dumps({"diffs": len(diffs), "first": diffs[:10],
                      "verdict": "PASS" if not diffs else "FAIL"},
                     ensure_ascii=False, indent=1))
    return 0 if not diffs else 1


if __name__ == "__main__":
    if len(sys.argv) > 1 and sys.argv[1] == "http":
        sys.exit(http(sys.argv[2]))
    fixture = pathlib.Path(sys.argv[2]) if len(sys.argv) > 2 else DEFAULT_FIXTURE
    sys.exit(static(fixture))
