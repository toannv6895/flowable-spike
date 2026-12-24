#!/usr/bin/env python3
"""Gate3 P5.1 (fixture tổng hợp quy mô): đếm bẩn 100k bản ghi qua dirty-check.

Hạt giống xác định theo khối 100: mỗi lớp lỗi có số lượng biết trước
(manifest), trùng khoá nằm trong cùng lô 10k (trần MAX_DIRTY_SAMPLES).
Đối chiếu countsByClass + dirtyInstances từng lô và tổng. Đây là fixture
tổng hợp thay bản sao dữ liệu thật (chưa có) — không tuyên bố số bẩn thật.

Chạy: QA_BASE_URL=http://localhost:18082 python3 gate3_dirty_scale.py [--rows 100000]
"""
import argparse
import collections
import json
import os
import time
import urllib.error
import urllib.request
import uuid

BASE = os.environ.get("QA_BASE_URL", "http://localhost:18082").rstrip("/")
HEADERS = {"X-User": "qa-admin", "X-Tenant": "qa-dirty3",
           "X-Groups": "admin", "Content-Type": "application/json"}
RUN = uuid.uuid4().hex[:6]
TYPE = f"qa_dirty_scale_{RUN}"
CUSTOMER = f"qa_dirty_customer_{RUN}"
LINE = f"qa_dirty_line_{RUN}"


def call(method, path, body=None):
    req = urllib.request.Request(
        BASE + path, method=method, headers=HEADERS,
        data=json.dumps(body).encode() if body is not None else None)
    try:
        with urllib.request.urlopen(req, timeout=120) as resp:
            raw = resp.read().decode()
            return resp.status, json.loads(raw) if raw else {}
    except urllib.error.HTTPError as e:
        raw = e.read().decode()
        try:
            return e.code, json.loads(raw) if raw else {}
        except json.JSONDecodeError:
            return e.code, {"raw": raw[:300]}


def field(name, type_ref="decimal", **kw):
    base = {"name": name, "typeRef": type_ref, "kind": "SCALAR",
            "required": False, "unique": False, "indexed": False,
            "searchable": False, "aggregatable": False,
            "defaultExpression": None, "computedExpression": None,
            "pattern": None, "minValue": None, "maxValue": None,
            "requiredWhen": None, "reference": None, "child": None,
            "labels": {"vi": name}, "order": 0, "projectable": True,
            "sensitive": False}
    base.update(kw)
    return base


def publish(type_key, fields, dictionary_key=None):
    body = {"tenantId": "qa-dirty3", "typeKey": type_key, "version": 0,
            "status": "DRAFT", "dictionaryKey": dictionary_key,
            "fields": fields, "allowedGroups": [], "initialStatus": "OPEN",
            "contentHash": None, "labels": {"vi": type_key}}
    s, r = call("POST", "/api/records/definitions", body)
    assert s in (200, 201), (s, r)
    s, r = call("POST", f"/api/records/definitions/{type_key}/publish", {})
    assert s in (200, 201), (s, r)


def setup():
    s, r = call("POST", "/api/data-dictionary/definitions", {
        "key": f"gate3-dirty-{RUN}", "name": "Gate3 dirty",
        "tenantId": "qa-dirty3", "version": 1,
        "types": [{"name": "DirtyStatus", "kind": "enum",
                   "enumValues": ["OPEN", "CLOSED"],
                   "labels": {"vi": "Trạng thái"}}]})
    assert s in (200, 201), (s, r)
    publish(CUSTOMER, [field("name", "string", required=True)])
    publish(LINE, [field("amount", required=True)])
    publish(TYPE, [
        field("code", "string", required=True, unique=True,
              pattern=r"[A-Z]+-[0-9]+"),
        field("amount", required=True, minValue="0", maxValue="1000000"),
        field("qty", "integer"),
        field("dueDate", "date"),
        field("status", "DirtyStatus"),
        field("customer", None, kind="REFERENCE",
              reference={"targetTypeKey": CUSTOMER, "onDelete": "BLOCK"}),
        field("lines", None, kind="CHILD_COLLECTION", projectable=False,
              child={"childTypeKey": LINE, "orderBy": "amount"}),
    ], dictionary_key=f"gate3-dirty-{RUN}")


# Khối 100: (số dòng, lớp lỗi kỳ vọng mỗi dòng, biến đổi dữ liệu)
def block_rows(block):
    rows, manifest = [], collections.Counter()
    dirty_refs = set()

    def add(idx, data, classes, business=None, external=None):
        ref = f"b{block}-{idx}"
        rows.append({"ref": ref,
                     "businessKey": business or f"BK-{block}-{idx}",
                     "externalId": external or f"EXT-{block}-{idx}",
                     "data": data})
        for c in classes:
            manifest[c] += 1
        if classes:
            dirty_refs.add(ref)

    def clean(idx):
        return {"code": f"PO-{block * 1000 + idx}", "amount": 100.5,
                "qty": 2, "dueDate": "2026-12-23", "status": "OPEN"}

    idx = 0
    for _ in range(66):
        add(idx, clean(idx), []); idx += 1
    specs = [
        (3, ["WRONG_TYPE"], lambda d: d.update(amount="abc")),
        (3, ["MISSING_REQUIRED"], lambda d: d.pop("amount")),
        (3, ["NUMERIC_AS_STRING"], lambda d: d.update(amount="123.45")),
        (2, ["INVALID_DATE"], lambda d: d.update(dueDate="23/12/2026")),
        (2, ["UNKNOWN_ENUM"], lambda d: d.update(status="PENDING")),
        (2, ["UNKNOWN_FIELD"], lambda d: d.update(truongLa="x")),
        (2, ["INVALID_PATTERN"], lambda d: d.update(code=f"po-{idx}")),
        (2, ["OUT_OF_RANGE"], lambda d: d.update(amount=-5)),
        (2, ["BROKEN_REFERENCE"], lambda d: d.update(customer="khong-phai-uuid")),
        (2, ["CHILD_DATA_EMBEDDED"],
         lambda d: d.update(lines=[{"amount": "1"}])),
    ]
    for count, classes, mutate in specs:
        for _ in range(count):
            data = clean(idx)
            mutate(data)
            if "INVALID_PATTERN" in classes:
                data["code"] = f"po-{block}-{idx}"
            add(idx, data, classes); idx += 1
    # Trùng khoá: mỗi cặp 2 dòng cùng khoá, cả hai bị đếm.
    for pair in range(2):
        for _ in range(2):
            add(idx, clean(idx), ["DUPLICATE_BUSINESS_KEY"],
                business=f"BK-DUP-{block}-{pair}"); idx += 1
    for _ in range(2):
        data = clean(idx)
        data["code"] = f"DUP-{block}"
        add(idx, data, ["DUPLICATE_UNIQUE_FIELD"]); idx += 1
    for _ in range(2):
        add(idx, clean(idx), ["DUPLICATE_EXTERNAL_ID"],
            external=f"EXT-DUP-{block}"); idx += 1
    # Đa lỗi một dòng: thiếu bắt buộc + enum lạ + trường lạ.
    for _ in range(3):
        data = clean(idx)
        data.pop("amount")
        data["status"] = "XXX"
        data["la"] = 1
        add(idx, data,
            ["MISSING_REQUIRED", "UNKNOWN_ENUM", "UNKNOWN_FIELD"]); idx += 1
    assert idx == 100, idx
    return rows, manifest, len(dirty_refs)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--rows", type=int, default=100000)
    args = ap.parse_args()
    assert args.rows % 10000 == 0
    setup()
    total_manifest = collections.Counter()
    total_dirty = 0
    batch_times = []
    mismatches = []
    for batch in range(args.rows // 10000):
        rows, manifest, dirty = [], collections.Counter(), 0
        for block in range(batch * 100, batch * 100 + 100):
            r, m, d = block_rows(block)
            rows += r
            manifest += m
            dirty += d
        start = time.perf_counter()
        s, report = call(
            "POST", f"/api/records/definitions/{TYPE}/dirty-check",
            {"samples": rows, "knownReferenceIds": {}})
        batch_times.append(round(time.perf_counter() - start, 3))
        if s != 200:
            mismatches.append({"batch": batch, "status": s, "body": report})
            continue
        got = collections.Counter(report.get("countsByClass", {}))
        if got != manifest or report.get("dirtyInstances") != dirty \
                or report.get("totalInstances") != 10000:
            mismatches.append({
                "batch": batch,
                "want": dict(manifest), "got": dict(got),
                "want_dirty": dirty,
                "got_dirty": report.get("dirtyInstances")})
        total_manifest += manifest
        total_dirty += dirty
    # Trần lô: 10.001 mẫu phải bị từ chối rõ.
    s_over, _ = call("POST", f"/api/records/definitions/{TYPE}/dirty-check",
                     {"samples": [{"ref": str(i), "data": {}}
                                  for i in range(10001)],
                      "knownReferenceIds": {}})
    verdict = "PASS" if not mismatches and s_over == 400 else "FAIL"
    print(json.dumps({
        "rows": args.rows, "batches": len(batch_times),
        "batch_seconds": batch_times,
        "manifest_total": dict(sorted(total_manifest.items())),
        "dirty_total": total_dirty,
        "over_cap_status": s_over,
        "mismatches": mismatches[:3], "verdict": verdict},
        ensure_ascii=False, indent=1))
    return 0 if verdict == "PASS" else 1


if __name__ == "__main__":
    raise SystemExit(main())
