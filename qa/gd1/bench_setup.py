#!/usr/bin/env python3
"""Publish định nghĩa bench E6 (qa_bench_*, tenant qa-bench) qua API.

Khớp seed_1m.sql: code unique+indexed, branch/status_code indexed,
name searchable, amount aggregatable (promoted), customer reference,
lines child_collection, total computed sum(lines.amount) aggregatable.
Chạy trước seed; DB bench phải trống loại này (publish lại cùng
version sẽ lỗi — dùng DB mới cho mỗi vòng cổng).
"""
import json
import os
import sys
import urllib.error
import urllib.request

BASE = os.environ.get("QA_BASE_URL", "http://localhost:8080").rstrip("/")
HEADERS = {"X-User": "qa-admin", "X-Tenant": "qa-bench",
           "X-Groups": "admin", "Content-Type": "application/json"}


def call(method, path, body=None):
    req = urllib.request.Request(
        BASE + path, method=method, headers=HEADERS,
        data=json.dumps(body).encode() if body is not None else None)
    try:
        with urllib.request.urlopen(req, timeout=60) as resp:
            text = resp.read().decode()
            return resp.status, json.loads(text) if text else {}
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode()[:500]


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


DEFS = [
    ("qa_bench_customer", [field("name", "string", required=True,
                                 searchable=True)]),
    ("qa_bench_line", [field("amount", required=True),
                       field("qty", required=True)]),
    ("qa_bench_order", [
        field("code", "string", required=True, unique=True, indexed=True),
        field("branch", "string", indexed=True),
        field("status_code", "string", indexed=True),
        field("name", "string", searchable=True),
        field("amount", aggregatable=True),
        field("customer", None, kind="REFERENCE", indexed=True,
              reference={"targetTypeKey": "qa_bench_customer",
                         "onDelete": "BLOCK"}),
        field("lines", None, kind="CHILD_COLLECTION", projectable=False,
              child={"childTypeKey": "qa_bench_line", "orderBy": "amount"}),
        field("total", aggregatable=True,
              computedExpression={"source": "sum(lines.amount)",
                                  "astHash": None, "semanticsVersion": 2,
                                  "legacy": False}),
    ]),
]


def main():
    for key, fields in DEFS:
        body = {"tenantId": "qa-bench", "typeKey": key, "version": 0,
                "status": "DRAFT", "dictionaryKey": None, "fields": fields,
                "allowedGroups": [], "initialStatus": "OPEN",
                "contentHash": None, "labels": {"vi": key}}
        status, resp = call("POST", "/api/records/definitions", body)
        print("create", key, status)
        if status not in (200, 201):
            print(resp)
            return 1
        status, resp = call(
            "POST", f"/api/records/definitions/{key}/publish", {})
        print("publish", key, status)
        if status not in (200, 201):
            print(resp)
            return 1
    # Kích hoạt ensureRegistry qua đường đọc (publish không gọi
    # recordstore): query rỗng để registry có hàng pending.
    status, resp = call("POST", "/api/records/qa_bench_order/query",
                        {"filter": None, "sort": [], "cursor": None,
                         "limit": 1, "offset": None})
    print("trigger registry query", status, str(resp)[:200])
    return 0 if status == 200 else 1


if __name__ == "__main__":
    sys.exit(main())
