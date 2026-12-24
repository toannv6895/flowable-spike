#!/usr/bin/env python3
"""QA F / E5 P5.2: corpus bẩn tổng hợp hạt giống cố định + manifest kỳ vọng.

Migration khô (lát E) phải báo ĐÚNG từng bản ghi theo lớp lỗi, không ép
kiểu im lặng, không dừng ở lỗi đầu tiên; quarantine đếm được. Script này
sinh dữ liệu + manifest; khi có endpoint chạy khô, đặt QA_DRYRUN_URL
(POST nhận {definition, instances} trả {issues:[{id,class}]}) để đối chiếu.

Chạy: python3 dirty_corpus.py [--out results/dirty.json] [--check]
"""
import argparse
import collections
import json
import os
import pathlib
import urllib.request

DEFINITION = {
    "typeKey": "qa_dirty_order",
    "fields": [
        {"name": "code", "type": "string", "required": True, "unique": True},
        {"name": "amount", "type": "decimal", "required": True},
        {"name": "qty", "type": "integer", "required": False},
        {"name": "dueDate", "type": "date", "required": False},
        {"name": "status", "type": "enum", "values": ["OPEN", "CLOSED"]},
        {"name": "customer", "type": "reference", "targetTypeKey": "qa_customer"},
    ],
}
# (id, data, lớp lỗi kỳ vọng) — mỗi lớp ít nhất 2 ca, gồm ca biên dễ ép ngầm.
ROWS = [
    ("ok-1", {"code": "A1", "amount": "100.10", "qty": "2",
              "dueDate": "2026-12-23", "status": "OPEN"}, []),
    ("ok-2", {"code": "A2", "amount": "0", "status": "CLOSED"}, []),
    ("type-1", {"code": "B1", "amount": "abc"}, ["wrong_type"]),
    ("type-2", {"code": "B2", "amount": "1.2.3"}, ["wrong_type"]),
    ("req-1", {"code": "C1"}, ["missing_required"]),
    ("req-2", {"amount": "10"}, ["missing_required"]),
    ("dup-1", {"code": "DUP", "amount": "1"}, ["duplicate_unique"]),
    ("dup-2", {"code": "DUP", "amount": "2"}, ["duplicate_unique"]),
    ("ref-1", {"code": "E1", "amount": "1", "customer": "khong-ton-tai"},
     ["broken_reference"]),
    ("ref-2", {"code": "E2", "amount": "1", "customer": 12345},
     ["broken_reference", "wrong_type"]),
    ("strnum-1", {"code": "F1", "amount": 100.1}, ["number_not_string"]),
    ("strnum-2", {"code": "F2", "amount": 0.30000000000000004},
     ["number_not_string", "float_artifact"]),
    ("date-1", {"code": "G1", "amount": "1", "dueDate": "23/12/2026"},
     ["bad_date"]),
    ("date-2", {"code": "G2", "amount": "1", "dueDate": "2026-02-30"},
     ["bad_date"]),
    ("enum-1", {"code": "H1", "amount": "1", "status": "PENDING"},
     ["unknown_enum"]),
    ("enum-2", {"code": "H2", "amount": "1", "status": "open"},
     ["unknown_enum"]),
    ("unknown-1", {"code": "I1", "amount": "1", "truongLa": "x"},
     ["unknown_field"]),
    ("empty-1", {"code": "", "amount": ""}, ["missing_required", "wrong_type"]),
    ("null-1", {"code": "J1", "amount": None}, ["missing_required"]),
    ("scale-1", {"code": "K1", "amount": "1.00"}, []),  # scale giữ nguyên
    ("big-1", {"code": "K2", "amount": "9007199254740993"}, []),
]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", default="")
    ap.add_argument("--check", action="store_true")
    args = ap.parse_args()
    payload = {"definition": DEFINITION,
               "instances": [{"id": i, "data": d} for i, d, _ in ROWS],
               "manifest": {i: classes for i, _, classes in ROWS}}
    counts = collections.Counter(c for _, _, cs in ROWS for c in cs)
    print(json.dumps({"rows": len(ROWS), "dirty_rows":
                      sum(1 for _, _, cs in ROWS if cs),
                      "classes": dict(sorted(counts.items()))},
                     ensure_ascii=False, indent=1))
    if args.out:
        pathlib.Path(args.out).parent.mkdir(parents=True, exist_ok=True)
        pathlib.Path(args.out).write_text(
            json.dumps(payload, ensure_ascii=False, indent=1))
    if args.check:
        url = os.environ.get("QA_DRYRUN_URL")
        if not url:
            print(json.dumps({"verdict": "BLOCKED",
                              "reason": "thiếu QA_DRYRUN_URL (lát E chưa có "
                                        "endpoint chạy khô)"}, ensure_ascii=False))
            return 2
        req = urllib.request.Request(
            url, method="POST", headers={"Content-Type": "application/json"},
            data=json.dumps({"definition": DEFINITION,
                             "instances": payload["instances"]}).encode())
        with urllib.request.urlopen(req, timeout=60) as resp:
            report = json.loads(resp.read())
        got = collections.defaultdict(list)
        for issue in report.get("issues", []):
            got[issue["id"]].append(issue["class"])
        mismatches = {i: {"want": sorted(cs), "got": sorted(got.get(i, []))}
                      for i, _, cs in ROWS if sorted(cs) != sorted(got.get(i, []))}
        print(json.dumps({"mismatches": mismatches,
                          "verdict": "PASS" if not mismatches else "FAIL"},
                         ensure_ascii=False, indent=1))
        return 0 if not mismatches else 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
