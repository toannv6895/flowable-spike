#!/usr/bin/env python3
"""HTTP probe GĐ2-A: definition publish -> dry-run -> execute."""
import json, urllib.request, urllib.error

BASE = "http://127.0.0.1:18092"
ADMIN = {"X-User": "admin-1", "X-Tenant": "tenant-a", "X-Groups": "admin"}
CREATOR = {"X-User": "creator", "X-Tenant": "tenant-a", "X-Groups": "staff"}
APPROVER = {"X-User": "approver-1", "X-Tenant": "tenant-a", "X-Groups": "approver"}
STAFF = {"X-User": "staff-2", "X-Tenant": "tenant-a", "X-Groups": "staff"}
fails = []

def call(method, path, headers, body=None, extra=None):
    req = urllib.request.Request(BASE + path, method=method,
        data=json.dumps(body).encode() if body is not None else None,
        headers={**headers, "Content-Type": "application/json", **(extra or {})})
    try:
        with urllib.request.urlopen(req) as resp:
            text = resp.read().decode()
            return resp.status, json.loads(text) if text else None
    except urllib.error.HTTPError as e:
        text = e.read().decode()
        try:
            return e.code, json.loads(text)
        except Exception:
            return e.code, text

def check(name, cond, detail=""):
    print(("PASS " if cond else "FAIL ") + name + (f" {detail}" if detail else ""))
    if not cond:
        fails.append(name)

def field(name):
    return {"name": name, "typeRef": "string", "kind": "SCALAR",
            "required": True, "unique": False, "indexed": False,
            "searchable": False, "aggregatable": False,
            "defaultExpression": None, "computedExpression": None,
            "pattern": None, "minValue": None, "maxValue": None,
            "requiredWhen": None, "reference": None, "child": None,
            "labels": {"vi": name}, "order": 0, "projectable": True,
            "sensitive": False}

# Record definitions document + note qua API GĐ1
for key, fields, initial, transitions in [
    ("document", [field("code")], "DRAFT",
     [{"name": "approve", "fromStatuses": ["DRAFT"],
       "toStatus": "APPROVED", "guardExpression": None,
       "callerGroups": ["approver"], "labels": {}}]),
    ("note", [field("text")], "active", []),
]:
    body = {"tenantId": "tenant-a", "typeKey": key, "version": 0,
            "status": "DRAFT", "dictionaryKey": None, "fields": fields,
            "allowedGroups": ["staff", "approver"],
            "initialStatus": initial, "contentHash": None, "labels": {},
            "transitions": transitions}
    s, r = call("POST", "/api/records/definitions", ADMIN, body)
    check(f"record draft {key}", s in (200, 201), f"{s} {r}")
    s, r = call("POST", f"/api/records/definitions/{key}/publish", ADMIN, {})
    check(f"record publish {key}", s == 200, f"{s} {r}")

s, doc = call("POST", "/api/records/document/instances", CREATOR,
              {"data": {"code": "DOC-H1"}})
check("create document", s in (200, 201), f"{s} {doc}")
doc_id, row_version = doc["id"], doc["rowVersion"]

action = {"actionKey": "approve_document",
          "labels": {"vi": "Duyệt", "en": "Approve"},
          "callerGroups": ["approver"], "targetTypeKey": "document",
          "inputs": [{"name": "note", "required": True}],
          "steps": [
              {"kind": "transition", "stepId": "approve",
               "transitionName": "approve"},
              {"kind": "create", "stepId": "log", "typeKey": "note",
               "fieldValues": {"text": {"kind": "input",
                                        "inputName": "note"}}}]}
s, r = call("POST", "/api/record-actions/definitions", STAFF, action)
check("non-admin draft forbidden", s == 403, f"{s} {r}")
s, r = call("POST", "/api/record-actions/definitions", ADMIN, action)
check("action draft", s == 201 and r["status"] == "DRAFT", f"{s} {r}")
s, r = call("POST", "/api/record-actions/definitions/approve_document/validate", ADMIN, {})
check("action validate", s == 200 and r["publishable"] is True, f"{s} {r}")
s, r = call("POST", "/api/record-actions/definitions/approve_document/publish", ADMIN, {})
check("action publish", s == 200 and r["status"] == "PUBLISHED"
      and len(r.get("contentHash") or "") == 64, f"{s} {r}")

s, r = call("GET", "/api/record-actions/available?targetTypeKey=document", APPROVER)
check("available approver", s == 200 and len(r) == 1
      and r[0]["labels"]["vi"] == "Duyệt", f"{s} {r}")
s, r = call("GET", "/api/record-actions/available?targetTypeKey=document", STAFF)
check("available staff empty", s == 200 and r == [], f"{s} {r}")

body = {"targetId": doc_id, "expectedRowVersion": row_version,
        "input": {"note": "đã duyệt"}}
s, r = call("POST", "/api/record-actions/approve_document/dry-run", APPROVER, body)
check("dry-run", s == 200 and r["status"] == "DRY_RUN" and r["dryRun"] is True
      and r["transitions"][0]["toStatus"] == "APPROVED"
      and len(r["created"]) == 1, f"{s} {r}")
s, r = call("GET", f"/api/records/document/instances/{doc_id}", APPROVER)
check("dry-run no write", s == 200 and r["status"] == "DRAFT", f"{s} {r}")

s, r = call("POST", "/api/record-actions/approve_document/execute", APPROVER, body)
check("execute missing idempotency key", s == 400
      and r["errorCode"] == "ACTION_IDEMPOTENCY_KEY_REQUIRED", f"{s} {r}")
s, r = call("POST", "/api/record-actions/approve_document/execute", APPROVER, body,
            {"Idempotency-Key": "http-idem-0001"})
check("execute", s == 200 and r["status"] == "SUCCEEDED"
      and r["dryRun"] is False, f"{s} {r}")
execution_id = r["executionId"]
s, r = call("POST", "/api/record-actions/approve_document/execute", APPROVER, body,
            {"Idempotency-Key": "http-idem-0001"})
check("execute replay", s == 200 and r["replayed"] is True
      and r["executionId"] == execution_id, f"{s} {r}")
s, r = call("GET", f"/api/record-actions/executions/{execution_id}", APPROVER)
check("execution lookup", s == 200 and r["status"] == "SUCCEEDED", f"{s} {r}")
s, r = call("GET", f"/api/records/document/instances/{doc_id}", APPROVER)
check("document approved", s == 200 and r["status"] == "APPROVED", f"{s} {r}")

s, r = call("POST", "/api/record-actions/definitions/approve_document/retire", ADMIN, {})
check("retire", s == 204, f"{s} {r}")
s, doc2 = call("POST", "/api/records/document/instances", CREATOR,
               {"data": {"code": "DOC-H2"}})
s, r = call("POST", "/api/record-actions/approve_document/execute", APPROVER,
            {"targetId": doc2["id"], "input": {"note": "x"}},
            {"Idempotency-Key": "http-idem-0002"})
check("execute after retire 404", s == 404
      and r["errorCode"] == "ACTION_NOT_FOUND", f"{s} {r}")
s, r = call("GET", "/api/record-actions/definitions/approve_document", APPROVER)
check("get after retire 404", s == 404, f"{s} {r}")

print(f"RESULT {'PASS' if not fails else 'FAIL ' + str(fails)}")
raise SystemExit(1 if fails else 0)
