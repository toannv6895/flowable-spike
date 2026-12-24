#!/usr/bin/env python3
"""HTTP probe hợp nhất GĐ2 A+B: publish định nghĩa forEach (cụm B)
qua HTTP/DB (cụm A) -> dry-run -> execute -> replay.

Chạy sau gd2a_http_probe.py trên cùng app/DB riêng (cổng 18092):
đã có loại document/note published trong tenant-a. Không đụng
stack UI Gate 8080/5173.
"""
import json
import urllib.error
import urllib.request

BASE = "http://127.0.0.1:18092"
ADMIN = {"X-User": "admin-1", "X-Tenant": "tenant-a", "X-Groups": "admin"}
APPROVER = {"X-User": "approver-1", "X-Tenant": "tenant-a",
            "X-Groups": "approver"}
CREATOR = {"X-User": "creator", "X-Tenant": "tenant-a",
           "X-Groups": "staff"}
fails = []


def call(method, path, headers, body=None, extra=None):
    req = urllib.request.Request(
        BASE + path, method=method,
        data=json.dumps(body).encode() if body is not None else None,
        headers={**headers, "Content-Type": "application/json",
                 **(extra or {})})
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
    print(("PASS " if cond else "FAIL ") + name
          + (f" {detail}" if detail and not cond else ""))
    if not cond:
        fails.append(name)


s, doc = call("POST", "/api/records/document/instances", CREATOR,
              {"data": {"code": "DOC-BULK-1"}})
check("create document", s in (200, 201), f"{s} {doc}")
doc_id, row_version = doc["id"], doc["rowVersion"]

action = {
    "actionKey": "bulk_notes_http",
    "labels": {"vi": "Tạo ghi chú hàng loạt", "en": "Bulk notes"},
    "callerGroups": ["approver"],
    "targetTypeKey": "document",
    "inputs": [{"name": "lines", "required": True}],
    "steps": [{
        "kind": "forEach", "stepId": "make_notes",
        "source": {"kind": "inputArray", "inputName": "lines"},
        "inner": {"kind": "create", "stepId": "make_notes",
                  "typeKey": "note",
                  "fieldValues": {"text": {"kind": "item",
                                           "fieldName": "text"}}},
    }],
}
s, r = call("POST", "/api/record-actions/definitions", ADMIN, action)
check("forEach draft", s == 201 and r["status"] == "DRAFT", f"{s} {r}")
check("forEach draft round-trips kind",
      r["steps"][0]["kind"] == "forEach"
      and r["steps"][0]["source"]["kind"] == "inputArray"
      and r["steps"][0]["inner"]["fieldValues"]["text"]["kind"] == "item",
      f"{r}")
s, r = call("POST", "/api/record-actions/definitions/bulk_notes_http"
            "/validate", ADMIN, {})
check("forEach validate", s == 200 and r["publishable"] is True,
      f"{s} {r}")
s, r = call("POST", "/api/record-actions/definitions/bulk_notes_http"
            "/publish", ADMIN, {})
check("forEach publish", s == 200 and r["status"] == "PUBLISHED"
      and len(r.get("contentHash") or "") == 64, f"{s} {r}")

# Nguồn mảng chưa khai phải bị validate chặn, không publish lọt.
bad = dict(action, actionKey="bulk_bad_http", inputs=[])
s, r = call("POST", "/api/record-actions/definitions", ADMIN, bad)
check("bad forEach draft", s == 201, f"{s} {r}")
s, r = call("POST", "/api/record-actions/definitions/bulk_bad_http"
            "/validate", ADMIN, {})
check("bad forEach validate blocked",
      s == 200 and r["publishable"] is False
      and any("lines" in issue for issue in r["issues"]), f"{s} {r}")

body = {"targetId": doc_id, "expectedRowVersion": row_version,
        "input": {"lines": [{"text": "dòng 1"}, {"text": "dòng 2"}]}}
s, r = call("POST", "/api/record-actions/bulk_notes_http/dry-run",
            APPROVER, body)
check("forEach dry-run", s == 200 and r["status"] == "DRY_RUN"
      and len(r["created"]) == 2, f"{s} {r}")

s, r = call("POST", "/api/record-actions/bulk_notes_http/execute",
            APPROVER, body, {"Idempotency-Key": "http-bulk-0001"})
check("forEach execute", s == 200 and r["status"] == "SUCCEEDED"
      and len(r["created"]) == 2, f"{s} {r}")
execution_id = r["executionId"]
created_ids = [c["id"] for c in r["created"]]
s, r = call("POST", "/api/record-actions/bulk_notes_http/execute",
            APPROVER, body, {"Idempotency-Key": "http-bulk-0001"})
check("forEach replay", s == 200 and r["replayed"] is True
      and r["executionId"] == execution_id
      and [c["id"] for c in r["created"]] == created_ids, f"{s} {r}")
for note_id in created_ids:
    s, r = call("GET", f"/api/records/note/instances/{note_id}",
                APPROVER)
    check(f"note {note_id[:8]} readable",
          s == 200 and r["data"]["text"].startswith("dòng"), f"{s} {r}")

print(f"RESULT {'PASS' if not fails else 'FAIL ' + str(fails)}")
raise SystemExit(1 if fails else 0)
