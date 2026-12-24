#!/usr/bin/env python3
"""Gate3 E3: differential API cũ phạm vi chạm, cây cũ vs cây mới.

Cùng chuỗi request xác định vào QA_BASE_OLD (flowable-refactor, trước GĐ1)
và QA_BASE_NEW (core-generic c642e67), DB trống riêng mỗi phía, trạng thái
LEGACY (chưa cắt chuyển). Phạm vi chạm GĐ1: data-dictionary (FieldDef mở
rộng additive), data-objects (adapter/telemetry/fence), master-data
(consumer, không sửa — đối chứng). Chuẩn hoá id/timestamp/version;
phân kỳ ngoài bảng P3.2 (chỉ áp sau cắt chuyển) = FAIL.

Chạy: QA_BASE_OLD=http://...:18081 QA_BASE_NEW=http://...:18082 \
      python3 gate3_differential.py
"""
import json
import os
import re
import sys
import urllib.error
import urllib.parse
import urllib.request

ADMIN = {"X-User": "qa-admin", "X-Tenant": "qa-diff3", "X-Groups": "admin",
         "Content-Type": "application/json"}
OTHER = {"X-User": "qa-admin", "X-Tenant": "qa-diff3-other",
         "X-Groups": "admin", "Content-Type": "application/json"}
NOGROUP = {"X-User": "qa-nobody", "X-Tenant": "qa-diff3",
           "Content-Type": "application/json"}

DICTIONARY = {
    "key": "gate3-dict", "name": "Gate3", "tenantId": "qa-diff3", "version": 1,
    "types": [
        {"name": "OrderStatus", "kind": "enum",
         "enumValues": ["OPEN", "CLOSED"], "labels": {"vi": "Trạng thái"}},
        {"name": "Gate3Order", "kind": "object", "labels": {"vi": "Đơn"},
         "fields": [
             {"name": "code", "typeRef": "string", "required": True,
              "labels": {"vi": "Mã"}},
             {"name": "branch", "typeRef": "string", "required": False,
              "labels": {"vi": "Chi nhánh"}},
             {"name": "amount", "typeRef": "decimal", "required": True,
              "labels": {"vi": "Số tiền"}},
             {"name": "qty", "typeRef": "integer", "required": False,
              "labels": {"vi": "Số lượng"}},
             {"name": "status", "typeRef": "OrderStatus", "required": False,
              "labels": {"vi": "Trạng thái"}},
             {"name": "note", "typeRef": "string", "required": False,
              "labels": {"vi": "Ghi chú"}},
             {"name": "ext", "typeRef": "string", "required": False,
              "labels": {"vi": "Mã ngoài"}}]}]}

DEFINITION = {"key": "gate3Order", "name": "Đơn gate3",
              "tenantId": "qa-diff3", "version": 1,
              "dictionaryKey": "gate3-dict", "typeName": "Gate3Order",
              "storageType": "INTERNAL", "lookupKeyField": "code",
              "externalIdField": "ext",
              "allowedGroups": []}

COLLECTION = {"key": "gate3Units", "name": "Đơn vị", "tenantId": "qa-diff3",
              "version": 1, "items": [
                  {"id": "cai", "label": "Cái", "value": "cai",
                   "sortOrder": 1, "favorite": False, "attributes": {}},
                  {"id": "kg", "label": "Kg", "value": "kg",
                   "sortOrder": 2, "favorite": True, "attributes": {}}]}


def steps():
    """(tên, method, path, body, headers, capture) — {id1}/{id2} thay sau."""
    s = []
    s.append(("dict-deploy", "POST", "/api/data-dictionary/definitions",
              DICTIONARY, ADMIN, None))
    s.append(("dict-list", "GET", "/api/data-dictionary/definitions",
              None, ADMIN, None))
    s.append(("dict-get", "GET", "/api/data-dictionary/definitions/gate3-dict",
              None, ADMIN, None))
    s.append(("dict-get-missing", "GET",
              "/api/data-dictionary/definitions/khong-co", None, ADMIN, None))
    s.append(("dict-validate-ok", "POST",
              "/api/data-dictionary/definitions/gate3-dict/validate/Gate3Order",
              {"code": "PO-1", "amount": 150.5, "status": "OPEN"}, ADMIN, None))
    s.append(("dict-validate-bad", "POST",
              "/api/data-dictionary/definitions/gate3-dict/validate/Gate3Order",
              {"amount": "abc", "status": "PENDING"}, ADMIN, None))
    s.append(("dict-list-nogroup", "GET", "/api/data-dictionary/definitions",
              None, NOGROUP, None))
    s.append(("def-deploy", "POST", "/api/data-objects/definitions",
              DEFINITION, ADMIN, None))
    s.append(("def-list", "GET", "/api/data-objects/definitions",
              None, ADMIN, None))
    s.append(("def-get", "GET", "/api/data-objects/definitions/gate3Order",
              None, ADMIN, None))
    s.append(("def-get-missing", "GET",
              "/api/data-objects/definitions/khong-co", None, ADMIN, None))
    for i in range(1, 11):
        s.append((f"inst-create-{i}", "POST",
                  "/api/data-objects/definitions/gate3Order/instances",
                  {"code": f"PO-{i}", "branch": ["HN", "HCM", "DN"][i % 3],
                   "amount": i * 1.5, "qty": i,
                   "status": "OPEN" if i % 2 else "CLOSED",
                   "note": f"Ghi chú {i}", "ext": f"EXT-{i}"}, ADMIN,
                  "id1" if i == 1 else ("id2" if i == 2 else None)))
    s.append(("inst-create-invalid", "POST",
              "/api/data-objects/definitions/gate3Order/instances",
              {"amount": "abc"}, ADMIN, None))
    s.append(("inst-create-missing-def", "POST",
              "/api/data-objects/definitions/khong-co/instances",
              {"code": "X"}, ADMIN, None))
    s.append(("inst-search-all", "GET",
              "/api/data-objects/definitions/gate3Order/instances?page=0&size=20",
              None, ADMIN, None))
    s.append(("inst-search-q", "GET",
              "/api/data-objects/definitions/gate3Order/instances?q="
              + urllib.parse.quote("Ghi chú 3"), None, ADMIN, None))
    s.append(("inst-search-filter", "GET",
              "/api/data-objects/definitions/gate3Order/instances?branch=HN",
              None, ADMIN, None))
    s.append(("inst-search-page2", "GET",
              "/api/data-objects/definitions/gate3Order/instances?page=1&size=4",
              None, ADMIN, None))
    s.append(("inst-get", "GET",
              "/api/data-objects/definitions/gate3Order/instances/{id1}",
              None, ADMIN, None))
    s.append(("inst-get-missing", "GET",
              "/api/data-objects/definitions/gate3Order/instances/999999",
              None, ADMIN, None))
    s.append(("inst-lookup", "GET",
              "/api/data-objects/definitions/gate3Order/lookup?externalId=EXT-2",
              None, ADMIN, None))
    s.append(("inst-lookup-missing", "GET",
              "/api/data-objects/definitions/gate3Order/lookup?externalId=PO-XXX",
              None, ADMIN, None))
    s.append(("inst-update", "PUT",
              "/api/data-objects/definitions/gate3Order/instances/{id1}",
              {"code": "PO-1", "branch": "HN", "amount": 999.25, "qty": 3,
               "status": "CLOSED", "note": "Đã sửa", "ext": "EXT-1"}, ADMIN, None))
    s.append(("inst-get-after-update", "GET",
              "/api/data-objects/definitions/gate3Order/instances/{id1}",
              None, ADMIN, None))
    s.append(("link-add", "POST", "/api/data-objects/instances/{id1}/links",
              {"linkType": "related", "targetType": "gate3Order",
               "targetId": "{id2}"}, ADMIN, None))
    s.append(("link-list", "GET", "/api/data-objects/instances/{id1}/links",
              None, ADMIN, None))
    s.append(("inst-other-tenant-list", "GET",
              "/api/data-objects/definitions/gate3Order/instances",
              None, OTHER, None))
    s.append(("def-other-tenant", "GET",
              "/api/data-objects/definitions/gate3Order", None, OTHER, None))
    s.append(("md-import", "POST", "/api/master-data/import",
              COLLECTION, ADMIN, None))
    s.append(("md-list", "GET", "/api/master-data/collections",
              None, ADMIN, None))
    s.append(("md-get", "GET", "/api/master-data/collections/gate3Units",
              None, ADMIN, None))
    s.append(("md-items", "GET", "/api/master-data/collections/gate3Units/items",
              None, ADMIN, None))
    s.append(("md-autocomplete", "GET",
              "/api/master-data/collections/gate3Units/autocomplete?q=c",
              None, ADMIN, None))
    s.append(("audit", "GET", "/api/data-objects/audit", None, ADMIN, None))
    s.append(("inst-delete", "DELETE",
              "/api/data-objects/definitions/gate3Order/instances/{id2}",
              None, ADMIN, None))
    s.append(("inst-get-deleted", "GET",
              "/api/data-objects/definitions/gate3Order/instances/{id2}",
              None, ADMIN, None))
    s.append(("inst-search-final", "GET",
              "/api/data-objects/definitions/gate3Order/instances?page=0&size=20",
              None, ADMIN, None))
    return s


VOLATILE = re.compile(
    r"^(id|.*[Ii]d|createdAt|updatedAt|.*_at|version|rowVersion|"
    r"timestamp|time|date)$")
UUID_RE = re.compile(r"[0-9a-f]{8}-[0-9a-f-]{27,}")
TS_RE = re.compile(r"\d{4}-\d{2}-\d{2}[T ]\d{2}:\d{2}:\d{2}[^\" ]*")


def normalize(node):
    if isinstance(node, dict):
        return {k: ("<volatile>" if VOLATILE.match(k) else normalize(v))
                for k, v in sorted(node.items())}
    if isinstance(node, list):
        return [normalize(v) for v in node]
    if isinstance(node, str):
        return TS_RE.sub("<ts>", UUID_RE.sub("<uuid>", node))
    return node


def call(base, method, path, body, headers, captures):
    for key, value in captures.items():
        path = path.replace("{" + key + "}", str(value))
    if body is not None:
        text = json.dumps(body)
        for key, value in captures.items():
            text = text.replace('"{' + key + '}"', str(value))
            text = text.replace("{" + key + "}", str(value))
        body = json.loads(text)
    req = urllib.request.Request(
        base.rstrip("/") + path, method=method, headers=headers,
        data=json.dumps(body).encode() if body is not None else None)
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            raw = resp.read().decode()
            return resp.status, json.loads(raw) if raw else {}
    except urllib.error.HTTPError as e:
        raw = e.read().decode()
        try:
            return e.code, json.loads(raw) if raw else {}
        except json.JSONDecodeError:
            return e.code, {"raw": raw[:300]}
    except OSError as e:
        return 0, {"error": str(e)}


def run(base):
    captures, results = {}, []
    for name, method, path, body, headers, capture in steps():
        status, payload = call(base, method, path, body, headers, captures)
        if capture and isinstance(payload, dict) and "id" in payload:
            captures[capture] = payload["id"]
        results.append((name, status, normalize(payload)))
    return results


def main():
    old, new = os.environ.get("QA_BASE_OLD"), os.environ.get("QA_BASE_NEW")
    if not old or not new:
        print(json.dumps({"verdict": "BLOCKED",
                          "reason": "thiếu QA_BASE_OLD/QA_BASE_NEW"}))
        return 2
    ro, rn = run(old), run(new)
    diffs = []
    for (name, so, bo), (_, sn, bn) in zip(ro, rn):
        if so != sn or bo != bn:
            diffs.append({"step": name, "old_status": so, "new_status": sn,
                          "old": bo, "new": bn})
    print(json.dumps({"steps": len(ro), "diffs": len(diffs),
                      "statuses_old": [s for _, s, _ in ro],
                      "first_diffs": diffs[:8],
                      "verdict": "PASS" if not diffs else "FAIL"},
                     ensure_ascii=False, indent=1, default=str))
    return 0 if not diffs else 1


if __name__ == "__main__":
    sys.exit(main())
