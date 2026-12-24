#!/usr/bin/env python3
"""QA gate2 / E1: backfill đua ghi + INVALID index recovery.

A. Backfill đua ghi: publish loại mới, seed thẳng SQL 200k bản ghi
   (slot NULL) trước khi registry tồn tại, kích hoạt registry qua
   query (promoted -> pending), 10 client ghi qua API (GET+PUT đổi
   amount) trong lúc worker backfill theo lô. Sau ready: slot <->
   JSONB lệch 0, dirty 0. Điều kiện: app chạy index-poll-ms nhỏ
   (vd 1000) để vòng cổng không chờ poll 60s mặc định.
B. INVALID recovery biểu thức: tạo trước INVALID index đúng tên
   registry sẽ dùng (unique concurrently trên dữ liệu trùng), kích
   hoạt registry; worker phải drop + tạo lại valid, hàng ready.
C. Unique trùng dữ liệu bẩn: seed trùng code, worker tạo unique
   thất bại -> hàng failed + last_error, KHÔNG còn INVALID index;
   sửa dữ liệu + admin reset status=ready -> worker tạo unique valid.

Chạy: QA_BASE_URL=... QA_PSQL="psql <url> -At" python3 e1_probe.py
"""
import concurrent.futures
import hashlib
import json
import os
import random
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.request
import uuid

BASE = os.environ.get("QA_BASE_URL", "http://localhost:8080").rstrip("/")
PSQL = os.environ.get("QA_PSQL", "psql -At")
RUN = uuid.uuid4().hex[:8]
TENANT = f"qa-e1-{RUN}"
HEADERS = {"X-User": "qa-admin", "X-Tenant": TENANT, "X-Groups": "admin",
           "Content-Type": "application/json"}
RESULTS = []


def check(name, ok, detail=""):
    RESULTS.append({"check": name, "verdict": "PASS" if ok else "FAIL",
                    "detail": str(detail)[:400]})
    print(f"{'PASS' if ok else 'FAIL':4} {name} {detail if not ok else ''}")
    return ok


def call(method, path, body=None):
    req = urllib.request.Request(
        BASE + path, method=method, headers=HEADERS,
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


def sql(query):
    proc = subprocess.run(PSQL.split() + ["-v", "ON_ERROR_STOP=1", "-c", query],
                          capture_output=True, text=True, timeout=600)
    if proc.returncode != 0:
        raise RuntimeError(proc.stderr.strip()[:500])
    return proc.stdout.strip()


def sql_may_fail(query):
    proc = subprocess.run(PSQL.split() + ["-c", query],
                          capture_output=True, text=True, timeout=600)
    return proc.returncode, proc.stdout.strip(), proc.stderr.strip()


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


def publish(type_key, fields):
    body = {"tenantId": TENANT, "typeKey": type_key, "version": 0,
            "status": "DRAFT", "dictionaryKey": None, "fields": fields,
            "allowedGroups": [], "initialStatus": "OPEN",
            "contentHash": None, "labels": {"vi": type_key}}
    s, r = call("POST", "/api/records/definitions", body)
    assert s in (200, 201), (s, r)
    s, r = call("POST", f"/api/records/definitions/{type_key}/publish", {})
    assert s in (200, 201), (s, r)


def trigger(type_key):
    s, r = call("POST", f"/api/records/{type_key}/query",
                {"filter": None, "sort": [], "cursor": None, "limit": 1,
                 "offset": None})
    assert s == 200, (s, r)


def registry(type_key):
    out = sql("select field_key||'|'||kind||'|'||coalesce(slot,'')||'|'||"
              "status||'|'||dirty_count from record_field_index "
              f"where tenant_id='{TENANT}' and type_key='{type_key}' "
              "order by field_key, kind")
    return [line.split("|") for line in out.splitlines() if line]


def wait_status(type_key, field_key, kind, want, timeout=300):
    deadline = time.time() + timeout
    while time.time() < deadline:
        for row in registry(type_key):
            if row[0] == field_key and row[1] == kind and row[3] == want:
                return row
        time.sleep(2)
    return None


def index_name(type_key, field_key, kind):
    material = f"{TENANT}|{type_key}|{field_key}|{kind}"
    return "ix_rec_" + hashlib.sha256(material.encode()).hexdigest()[:20]


def seed(type_key, count, code_expr, amount_slot="null",
         text_slot_expr=None):
    sql(
        "insert into record_instance (id, tenant_id, type_key, "
        "type_version, business_key, status, data, source, created_at, "
        "created_by, updated_at, updated_by, prom_text_1, prom_num_1) "
        f"select md5('e1-{RUN}-{type_key}-'||i)::uuid, '{TENANT}', "
        f"'{type_key}', 1, 'BK-'||i, 'OPEN', "
        "jsonb_build_object('code', " + code_expr + ", 'branch', 'HN', "
        "'amount', ((i % 10000)/100.0)::text), 'import', "
        "timestamptz '2026-01-01', 'qa-seed', timestamptz '2026-01-01', "
        f"'qa-seed', {text_slot_expr or code_expr}, {amount_slot} "
        f"from generate_series(1,{count}) as i")


def scenario_backfill_race():
    type_key = f"qa_e1_order_{RUN}"
    publish(type_key, [
        field("code", "string", required=True, unique=True, indexed=True),
        field("branch", "string", indexed=True),
        field("amount", aggregatable=True)])
    seed(type_key, 200_000, "'C-'||i")
    trigger(type_key)  # registry: promoted pending (đã có dữ liệu)
    rows = registry(type_key)
    check("A registry pending khi seed trước",
          any(r[0] == "amount" and r[3] == "pending" for r in rows), rows)

    stop = threading.Event()
    stats = {"ok": 0, "conflict": 0, "error": 0}
    lock = threading.Lock()

    def writer(wid):
        rng = random.Random(1000 + wid)
        while not stop.is_set():
            i = rng.randint(1, 200_000)
            h = hashlib.md5(f"e1-{RUN}-{type_key}-{i}".encode()).hexdigest()
            rid = f"{h[:8]}-{h[8:12]}-{h[12:16]}-{h[16:20]}-{h[20:]}"
            s, cur = call("GET", f"/api/records/{type_key}/instances/{rid}")
            if s != 200:
                with lock:
                    stats["error"] += 1
                continue
            data = dict(cur.get("data") or {})
            data["amount"] = f"{rng.randint(0, 99999) / 100:.2f}"
            s, _ = call("PUT", f"/api/records/{type_key}/instances/{rid}",
                        {"id": rid, "rowVersion": cur.get("rowVersion"),
                         "data": data})
            with lock:
                stats["ok" if s == 200 else
                      "conflict" if s == 409 else "error"] += 1

    with concurrent.futures.ThreadPoolExecutor(10) as pool:
        futs = [pool.submit(writer, w) for w in range(10)]
        row = wait_status(type_key, "amount", "promoted", "ready",
                          timeout=600)
        # Ghi thêm một lúc sau ready để đua cả cửa sổ ensure-index.
        time.sleep(5)
        stop.set()
        for f in futs:
            f.result(timeout=120)
    check("A backfill ready dưới ghi đua", row is not None, registry(type_key))
    check("A writer ghi thành công đáng kể", stats["ok"] >= 50, stats)
    mismatch = int(sql(
        "select count(*) from record_instance "
        f"where tenant_id='{TENANT}' and type_key='{type_key}' "
        "and deleted_at is null and prom_num_1 is distinct from "
        "safe_numeric(data->>'amount')"))
    check("A slot<->JSONB lệch 0 sau đua ghi", mismatch == 0, mismatch)
    code_mismatch = int(sql(
        "select count(*) from record_instance "
        f"where tenant_id='{TENANT}' and type_key='{type_key}' "
        "and deleted_at is null and prom_text_1 is distinct from "
        "data->>'code'"))
    check("A slot code lệch 0", code_mismatch == 0, code_mismatch)
    # Registry ready chưa gồm chỉ mục sắp xếp xong: ensure-index có
    # thể deadlock thoáng qua với autovacuum/ghi dài rồi thử lại.
    # Chờ hồi phục thật (không INVALID + đủ asc/desc cho amount).
    deadline = time.time() + 300
    invalid = -1
    while time.time() < deadline:
        invalid = int(sql(
            "select count(*) from pg_index i join pg_class c "
            "on c.oid=i.indexrelid where not i.indisvalid "
            "and c.relname like 'ix_rec_%'"))
        if invalid == 0:
            break
        time.sleep(5)
    check("A không INVALID index sau hồi phục ensure-index",
          invalid == 0, invalid)
    print("A stats", stats, "registry", registry(type_key))


def scenario_invalid_expression():
    type_key = f"qa_e1_inv_{RUN}"
    # Trường indexed TEXT nay auto-promotion; biểu thức còn cho
    # trường số indexed không aggregatable (safe_numeric).
    publish(type_key, [field("score", "decimal", indexed=True),
                       field("amount", aggregatable=True)])
    seed(type_key, 2_000, "'C-'||i")
    name = index_name(type_key, "score", "expression") + "_v3"
    # INVALID thật: unique concurrently trên tenant trùng -> lỗi, để
    # lại INVALID đúng tên registry sắp dùng (mô phỏng chết giữa tạo).
    rc, _, err = sql_may_fail(
        f"create unique index concurrently {name} on record_instance "
        "(tenant_id) where deleted_at is null")
    invalid_before = int(sql(
        "select count(*) from pg_index i join pg_class c "
        f"on c.oid=i.indexrelid where c.relname='{name}' "
        "and not i.indisvalid"))
    check("B dựng được INVALID index", rc != 0 and invalid_before == 1,
          f"rc={rc} invalid={invalid_before} err={err[:200]}")
    trigger(type_key)
    row = wait_status(type_key, "score", "expression", "ready",
                      timeout=300)
    valid = int(sql(
        "select count(*) from pg_index i join pg_class c "
        f"on c.oid=i.indexrelid where c.relname='{name}' and i.indisvalid"))
    check("B worker drop INVALID + tạo lại valid, hàng ready",
          row is not None and valid == 1,
          f"row={row} valid={valid} registry={registry(type_key)}")


def scenario_unique_dirty():
    type_key = f"qa_e1_uq_{RUN}"
    # Unique số: slot prom_text_1 đã có unique index toàn bảng từ
    # loại khác nên seed trùng text bị chặn ngay ở insert (bất biến
    # giữ, nhưng import bẩn không vào được quarantine — ghi báo cáo).
    # prom_num_1 chưa có unique index: seed trùng vào được.
    publish(type_key, [
        field("code", "decimal", required=True, unique=True),
        field("amount", aggregatable=True)])
    seed(type_key, 2_000, "'123.45'", amount_slot="123.45",
         text_slot_expr="'C-'||i")
    trigger(type_key)
    row = wait_status(type_key, "code", "promoted", "failed", timeout=300)
    # Chỉ mục đang CREATE CONCURRENTLY cũng indisvalid=false tạm
    # thời; chờ hồi phục/dọn xong mới kết luận còn INVALID sót.
    deadline = time.time() + 300
    invalid = -1
    while time.time() < deadline:
        invalid = int(sql(
            "select count(*) from pg_index i join pg_class c "
            "on c.oid=i.indexrelid where not i.indisvalid "
            "and c.relname like 'ix_rec_%'"))
        if invalid == 0:
            break
        time.sleep(5)
    check("C unique trùng -> failed, không để INVALID index",
          row is not None and invalid == 0,
          f"row={row} invalid={invalid} registry={registry(type_key)}")
    # Sửa dữ liệu + admin reset (failed là terminal theo thiết kế):
    sql("update record_instance set data = jsonb_set(data,'{code}',"
        "to_jsonb((1000 + substring(business_key from 4)::int)::text)), "
        "prom_num_1 = 1000 + substring(business_key from 4)::int "
        f"where tenant_id='{TENANT}' and type_key='{type_key}'")
    sql("update record_field_index set status='ready', last_error=null "
        f"where tenant_id='{TENANT}' and type_key='{type_key}' "
        "and field_key='code' and kind='promoted'")
    name = index_name(type_key, "code", "promoted") + "_uq2"
    deadline = time.time() + 300
    valid = 0
    while time.time() < deadline:
        valid = int(sql(
            "select count(*) from pg_index i join pg_class c "
            f"on c.oid=i.indexrelid where c.relname='{name}' "
            "and i.indisvalid"))
        if valid == 1:
            break
        time.sleep(2)
    check("C sau sửa bẩn + reset, unique index valid", valid == 1,
          f"valid={valid} registry={registry(type_key)}")


def main():
    only = os.environ.get("E1_ONLY", "")
    if only in ("", "a"):
        scenario_backfill_race()
    if only in ("", "b"):
        scenario_invalid_expression()
    if only in ("", "c"):
        scenario_unique_dirty()
    failed = [r for r in RESULTS if r["verdict"] == "FAIL"]
    print(json.dumps({"run": RUN, "tenant": TENANT, "results": RESULTS},
                     ensure_ascii=False, indent=1))
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
