"""QA GĐ2 dùng chung: client HTTP + sổ kết quả. Không chứa oracle.

Chạy trên app riêng (cổng 18084) + PostgreSQL riêng; không đụng stack
UI Gate 8080/5173. Env: QA_BASE_URL, QA_TENANT_PREFIX.
"""
import json
import os
import urllib.error
import urllib.request
import uuid

BASE = os.environ.get("QA_BASE_URL", "http://127.0.0.1:18084").rstrip("/")
RUN = uuid.uuid4().hex[:8]
RESULTS = []


def headers(tenant, user="qa-admin", groups="admin"):
    h = {"X-User": user, "X-Tenant": tenant,
         "Content-Type": "application/json"}
    if groups:
        h["X-Groups"] = groups
    return h


def call(method, path, tenant, body=None, user="qa-admin", groups="admin"):
    req = urllib.request.Request(
        BASE + path, method=method, headers=headers(tenant, user, groups),
        data=json.dumps(body).encode() if body is not None else None)
    try:
        with urllib.request.urlopen(req, timeout=60) as resp:
            text = resp.read().decode()
            return resp.status, json.loads(text) if text else {}
    except urllib.error.HTTPError as e:
        text = e.read().decode()
        try:
            return e.code, json.loads(text) if text else {}
        except json.JSONDecodeError:
            return e.code, {"raw": text[:300]}


def check(name, ok, detail=""):
    RESULTS.append({"check": name, "verdict": "PASS" if ok else "FAIL",
                    "detail": str(detail)[:500]})
    print(f"{'PASS' if ok else 'FAIL':4} {name}"
          + (f" :: {detail}" if not ok and detail else ""))
    return ok


def blocked(name, detail=""):
    RESULTS.append({"check": name, "verdict": "BLOCKED",
                    "detail": str(detail)[:500]})
    print(f"BLOCKED {name} :: {detail}")


def summary(title):
    p = sum(1 for r in RESULTS if r["verdict"] == "PASS")
    f = sum(1 for r in RESULTS if r["verdict"] == "FAIL")
    b = sum(1 for r in RESULTS if r["verdict"] == "BLOCKED")
    print(f"\n== {title}: PASS {p} / FAIL {f} / BLOCKED {b} "
          f"(tổng {len(RESULTS)}) ==")
    return p, f, b


def field(name, type_ref="string", **kw):
    d = {"name": name, "typeRef": type_ref, "kind": "SCALAR",
         "required": False, "unique": False, "indexed": False,
         "searchable": False, "aggregatable": False,
         "defaultExpression": None, "computedExpression": None,
         "pattern": None, "minValue": None, "maxValue": None,
         "requiredWhen": None, "reference": None, "child": None,
         "labels": {"vi": name}, "order": 0, "projectable": True,
         "sensitive": False}
    d.update(kw)
    return d


def publish(tenant, type_key, fields, transitions, initial_status):
    body = {"tenantId": tenant, "typeKey": type_key, "version": 0,
            "status": "DRAFT", "dictionaryKey": None, "fields": fields,
            "allowedGroups": [], "initialStatus": initial_status,
            "contentHash": None, "labels": {"vi": type_key},
            "transitions": transitions}
    s, r = call("POST", "/api/records/definitions", tenant, body)
    assert s in (200, 201), (type_key, s, r)
    s, r = call("POST", f"/api/records/definitions/{type_key}/publish",
                tenant, {})
    assert s in (200, 201), (type_key, s, r)
    return r


def create(tenant, type_key, data, client_id=None):
    return call("POST", f"/api/records/{type_key}/instances", tenant,
                {"clientId": client_id, "parentId": None,
                 "businessKey": None, "externalId": None, "data": data})


def transition(tenant, type_key, rid, name, row_version):
    return call(
        "POST",
        f"/api/records/{type_key}/instances/{rid}/transitions/{name}",
        tenant, {"rowVersion": row_version})
