#!/usr/bin/env python3
"""Sinh requests.jsonl cho differential E3 phạm vi chạm gate2.

Hai phía (cây cũ gd1gate-tree / cây mới) cùng DB trống, phát cùng
chuỗi request xác định: publish loại records, tạo bản ghi, query
lọc/sắp hai chiều/count/aggregate/reference, và đọc API cũ
data-objects (definitions/audit). Chuẩn hoá volatile do
differential_qf85ii.py http đảm nhiệm.
"""
import json
import sys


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


def req(method, path, body=None):
    return {"method": method, "path": path, "body": body,
            "actor": {"user": "qa-admin", "tenant": "qa-diff",
                      "groups": ["admin"]}}


def main():
    out = []
    definition = {"tenantId": "qa-diff", "typeKey": "diff_order",
                  "version": 0, "status": "DRAFT", "dictionaryKey": None,
                  "fields": [
                      field("code", "string", required=True, unique=True,
                            indexed=True),
                      field("branch", "string", indexed=True),
                      field("status_code", "string", indexed=True),
                      field("amount", aggregatable=True),
                      field("note", "string", searchable=True)],
                  "allowedGroups": [], "initialStatus": "OPEN",
                  "contentHash": None, "labels": {"vi": "diff_order"}}
    out.append(req("POST", "/api/records/definitions", definition))
    out.append(req("POST", "/api/records/definitions/diff_order/publish", {}))
    branches = ["HN", "HCM", "DN"]
    for i in range(1, 31):
        out.append(req("POST", "/api/records/diff_order/instances", {
            "typeKey": "diff_order",
            "clientId": f"00000000-0000-4000-8000-{i:012d}",
            "parentId": None, "businessKey": f"PO-{i}",
            "externalId": None,
            "data": {"code": f"PO-{i}", "branch": branches[i % 3],
                     "status_code": "OPEN" if i % 2 else "CLOSED",
                     "amount": f"{i * 1.5:.2f}",
                     "note": f"Ghi chú {i}"}}))
    # Trùng unique + trùng clientId khác payload: mã lỗi phải khớp.
    out.append(req("POST", "/api/records/diff_order/instances", {
        "typeKey": "diff_order", "clientId": None, "parentId": None,
        "businessKey": "PO-DUP", "externalId": None,
        "data": {"code": "PO-1", "branch": "HN", "amount": "1.00"}}))
    queries = [
        {"filter": {"field": "branch", "op": "eq", "value": "HN"},
         "sort": [{"field": "amount", "ascending": False}],
         "cursor": None, "limit": 5, "offset": None},
        {"filter": {"and": [
            {"field": "status_code", "op": "eq", "value": "OPEN"},
            {"field": "branch", "op": "eq", "value": "HN"}]},
         "sort": [{"field": "amount", "ascending": True}],
         "cursor": None, "limit": 5, "offset": None},
        {"filter": {"field": "branch", "op": "eq", "value": "HN"},
         "sort": [], "cursor": None, "limit": 1, "offset": None},
        {"filter": {"field": "note", "op": "contains", "value": "chú 1"},
         "sort": [], "cursor": None, "limit": 50, "offset": None},
        {"filter": None, "sort": [{"field": "amount", "ascending": True}],
         "cursor": None, "limit": 5, "offset": 5},
    ]
    for q in queries:
        out.append(req("POST", "/api/records/diff_order/query", q))
    out.append(req("POST", "/api/records/diff_order/aggregate", {
        "groupByField": "branch",
        "measures": [{"function": "SUM", "field": "amount"},
                     {"function": "COUNT", "field": None},
                     {"function": "AVG", "field": "amount"}],
        "filter": None}))
    out.append(req("GET", "/api/records/definitions"))
    out.append(req("GET", "/api/data-objects/definitions"))
    out.append(req("GET", "/api/data-objects/audit"))
    for item in out:
        print(json.dumps(item, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    sys.exit(main())
