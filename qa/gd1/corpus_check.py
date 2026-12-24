#!/usr/bin/env python3
"""QA F / E2: kiểm tra tính toàn vẹn corpus hợp đồng + khoảng trống tới >=500 ca.

Chạy được ngay trên khung S0 (không cần Java/Postgres). Không sửa corpus:
contracts/ thuộc integrator; ca mở rộng QA nằm ở corpus_expansion.json
cùng thư mục, chỉ vào hợp đồng qua integrator + đặc tả cùng diff.

Thoát 0 = corpus hiện tại toàn vẹn (dù chưa đủ 500; thiếu ghi GAP).
Thoát 1 = corpus hỏng (trùng id, expected sai hình, decimal không phải chuỗi...).
"""
import collections
import hashlib
import json
import pathlib
import re
import sys
from decimal import Decimal, InvalidOperation

ROOT = pathlib.Path(__file__).resolve().parents[2]
CORPUS = ROOT / "contracts/expression/corpus.json"
EXPANSION = pathlib.Path(__file__).with_name("corpus_expansion.json")
EXPECTED_SHA = "753b53b8265e735d92dda3cddbc8225b9065581ae113d993318d36b2fc5e5259"
# Hạng mục bắt buộc mở rộng GĐ1 (gd1-design §6 / checklist E2).
REQUIRED_NEW_CATS = {
    "enum": 13, "reference": 11, "context": 12, "timezone": 15,
    "collation": 16,
}  # sàn tối thiểu; corpus hợp đồng 2026-12-23 tối đã 561 ca (lát A)
DEC_RE = re.compile(r"^-?(0|[1-9]\d*)(\.\d+)?([eE][+-]?\d+)?$")


def check_decimal(value, where, problems):
    if not isinstance(value, str) or not DEC_RE.match(value):
        problems.append(f"{where}: decimal không phải chuỗi hợp lệ: {value!r}")
        return
    try:
        Decimal(value)
    except InvalidOperation:
        problems.append(f"{where}: Decimal không parse được: {value!r}")


def walk_scope(scope, where, problems):
    if isinstance(scope, dict):
        if set(scope) == {"$dec"}:
            check_decimal(scope["$dec"], where, problems)
        else:
            for k, v in scope.items():
                walk_scope(v, f"{where}.{k}", problems)
    elif isinstance(scope, list):
        for i, v in enumerate(scope):
            walk_scope(v, f"{where}[{i}]", problems)
    elif isinstance(scope, float):
        problems.append(f"{where}: float trong scope (mất chính xác): {scope!r}")


def main():
    raw = CORPUS.read_bytes()
    sha = hashlib.sha256(raw).hexdigest()
    data = json.loads(raw)
    cases = data["cases"]
    problems, gaps, error_without_code = [], [], []
    if sha != EXPECTED_SHA:
        gaps.append(f"SHA corpus đổi so với S0 ({sha}); hợp lệ chỉ khi kèm "
                    "đặc tả + lý do ngữ nghĩa cùng diff (luật contracts/README).")
    ids = [c["id"] for c in cases]
    for dup, n in collections.Counter(ids).items():
        if n > 1:
            problems.append(f"trùng id {dup} x{n}")
    for c in cases:
        where = c.get("id", "?")
        if not c.get("custom"):
            problems.append(f"{where}: thiếu custom")
        exp = c.get("expected", {})
        if exp.get("t") not in {"dec", "str", "bool", "date", "datetime", "null", "error", "type"}:
            problems.append(f"{where}: expected.t lạ {exp.get('t')!r}")
        if exp.get("t") == "dec":
            check_decimal(exp.get("v"), where + ".expected", problems)
        if exp.get("t") == "error" and not exp.get("code"):
            error_without_code.append(where)
        walk_scope(c.get("scope", {}), where + ".scope", problems)
    if error_without_code:
        gaps.append(f"{len(error_without_code)} ca error chưa có error code "
                    "kỳ vọng (E2 đòi so cả mã lỗi + vị trí khi đặc tả chốt): "
                    + ", ".join(error_without_code[:5]) + "...")
    cats = collections.Counter(c["cat"] for c in cases)
    total = len(cases)
    expansion = []
    if EXPANSION.exists():
        expansion = json.loads(EXPANSION.read_text())["cases"]
        exp_cats = collections.Counter(c["cat"] for c in expansion)
        overlap = set(ids) & {c["id"] for c in expansion}
        if overlap:
            problems.append(f"id mở rộng trùng corpus hợp đồng: {sorted(overlap)[:5]}")
    else:
        exp_cats = collections.Counter()
        gaps.append("chưa có corpus_expansion.json (chạy corpus_expand.py)")
    for cat, need in REQUIRED_NEW_CATS.items():
        have = cats.get(cat, 0) + exp_cats.get(cat, 0) + exp_cats.get(cat + "-vi", 0) + exp_cats.get(cat + "-large", 0)
        if have < need:
            gaps.append(f"hạng mục {cat}: {have}/{need} ca")
    combined = total + len(expansion)
    if combined < 500:
        gaps.append(f"tổng corpus+mở rộng {combined}/500 ca")
    print(json.dumps({
        "corpus_cases": total, "corpus_sha256": sha,
        "categories": dict(sorted(cats.items())),
        "expected_types": dict(sorted(collections.Counter(
            c["expected"]["t"] for c in cases).items())),
        "expansion_cases": len(expansion),
        "expansion_categories": dict(sorted(exp_cats.items())),
        "combined": combined, "problems": problems, "gaps": gaps,
        "verdict": "FAIL" if problems else ("PASS_WITH_GAPS" if gaps else "PASS"),
    }, ensure_ascii=False, indent=1))
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
