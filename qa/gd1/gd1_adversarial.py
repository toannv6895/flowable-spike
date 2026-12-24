#!/usr/bin/env python3
"""QA đối kháng GĐ1 đóng blocked (ngưỡng: gd1-promotion50-thresholds.md).

Ca: ghi API đồng thời lúc backfill, tenant thứ hai nóng cùng typeKey,
demote/đổi tên trường promoted, transition GĐ2 lát 1 qua HTTP/PG thật.
Mode kill-setup/kill-verify phục vụ ca kill worker giữa CREATE INDEX
(orchestration giết/khởi động lại app ở ngoài).

Chạy: QA_BASE_URL=... QA_PSQL="psql ... -At" python3 gd1_adversarial.py
      [main|kill-setup|kill-verify]  (kill-* dùng QA_KILL_STATE=file)
"""
import concurrent.futures
import json
import os
import statistics
import subprocess
import sys
import time
import urllib.error
import urllib.request
import uuid

BASE = os.environ.get("QA_BASE_URL", "http://127.0.0.1:18081").rstrip("/")
PSQL = os.environ.get("QA_PSQL", "psql -At")
RUN = uuid.uuid4().hex[:6]
RESULTS = []


def check(name, ok, detail=""):
    RESULTS.append({"check": name, "verdict": "PASS" if ok else "FAIL",
                    "detail": str(detail)[:600]})
    print(f"{'PASS' if ok else 'FAIL':4} {name} {detail if not ok else ''}",
          flush=True)
    return ok


def headers(tenant):
    return {"X-User": "qa-admin", "X-Tenant": tenant, "X-Groups": "admin",
            "Content-Type": "application/json"}


def call(method, path, tenant, body=None):
    req = urllib.request.Request(
        BASE + path, method=method, headers=headers(tenant),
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


def sql(query):
    proc = subprocess.run(PSQL.split() + ["-v", "ON_ERROR_STOP=1", "-c", query],
                          capture_output=True, text=True, timeout=900)
    if proc.returncode != 0:
        raise RuntimeError(proc.stderr.strip()[:500])
    return proc.stdout.strip()


def field(name, type_ref="decimal", **kw):
    base = {"name": name, "typeRef": type_ref, "kind": "SCALAR",
            "required": False, "unique": False, "indexed": False,
            "searchable": False, "aggregatable": False,
            "defaultExpression": None, "computedExpression": None,
            "pattern": None, "minValue": None, "maxValue": None,
            "requiredWhen": None, "reference": None, "child": None,
            "labels": {"" if False else "vi": name}, "order": 0,
            "projectable": True, "sensitive": False}
    base.update(kw)
    return base


def publish(tenant, type_key, fields, transitions=None, initial="OPEN"):
    body = {"tenantId": tenant, "typeKey": type_key, "version": 0,
            "status": "DRAFT", "dictionaryKey": None, "fields": fields,
            "allowedGroups": [], "initialStatus": initial,
            "contentHash": None, "labels": {"vi": type_key},
            "transitions": transitions or []}
    s, r = call("POST", "/api/records/definitions", tenant, body)
    if s not in (200, 201):
        return s, r
    return call("POST", f"/api/records/definitions/{type_key}/publish",
                tenant, {})


def hot_fields():
    return [field("code", "string", required=True, unique=True, indexed=True),
            field("branch", "string", indexed=True),
            field("status_code", "string", indexed=True),
            field("region", "string", indexed=True),
            field("channel", "string", indexed=True),
            field("amount", aggregatable=True),
            field("total", aggregatable=True),
            field("name", "string", searchable=True)]


def seed_hot(tenant, key, rows, hn_mod=5, tag="adv"):
    sql(f"""
    insert into record_instance
      (id, tenant_id, type_key, type_version, business_key, status, data,
       source, created_at, created_by, updated_at, updated_by)
    select md5('{tag}-{RUN}-{tenant}-{key}-' || i)::uuid, '{tenant}',
      '{key}', 1, 'PO-' || i, 'OPEN',
      jsonb_build_object(
        'code', 'PO-{tag}-' || i,
        'branch', case when i % {hn_mod} = 0 then 'HN' else 'HCM' end,
        'status_code', case when i % 3 = 0 then 'OPEN' else 'CLOSED' end,
        'region', 'R' || (i % 7),
        'channel', (array['web','store','partner'])[1 + i % 3],
        'amount', ((i % 10000) / 100.0)::text,
        'total', ((i % 10000) / 50.0)::text,
        'name', 'Khách hàng ' || i),
      'import', timestamptz '2026-01-01', 'qa-seed',
      timestamptz '2026-01-01', 'qa-seed'
    from generate_series(1, {rows}) as i""")


def activate(tenant, key):
    return call("POST", f"/api/records/{key}/query", tenant,
                {"filter": None, "sort": [], "cursor": None,
                 "limit": 1, "offset": None})


def wait_ready(tenant, key, timeout=900):
    deadline = time.time() + timeout
    while time.time() < deadline:
        counts = sql("select status || ':' || count(*) from "
                     "record_field_index where "
                     f"tenant_id='{tenant}' and type_key='{key}' "
                     "group by status order by status")
        if "pending" not in counts:
            return counts
        time.sleep(3)
    return "TIMEOUT " + counts


def mismatch(tenant, key):
    return int(sql(f"""
        select count(*) from record_instance r
        join record_field_index f
          on f.tenant_id=r.tenant_id and f.type_key=r.type_key
         and f.kind='promoted' and f.status='ready'
        where r.tenant_id='{tenant}' and r.type_key='{key}'
          and r.deleted_at is null and (
          (f.slot='prom_text_1' and r.prom_text_1 is distinct from r.data->>f.field_key) or
          (f.slot='prom_text_2' and r.prom_text_2 is distinct from r.data->>f.field_key) or
          (f.slot='prom_text_3' and r.prom_text_3 is distinct from r.data->>f.field_key) or
          (f.slot='prom_text_4' and r.prom_text_4 is distinct from r.data->>f.field_key) or
          (f.slot='prom_num_1' and r.prom_num_1 is distinct from safe_numeric(r.data->>f.field_key)) or
          (f.slot='prom_num_2' and r.prom_num_2 is distinct from safe_numeric(r.data->>f.field_key)) or
          (f.slot='prom_num_3' and r.prom_num_3 is distinct from safe_numeric(r.data->>f.field_key)) or
          (f.slot='prom_num_4' and r.prom_num_4 is distinct from safe_numeric(r.data->>f.field_key)))"""))


def query_total(tenant, key, filt):
    s, r = call("POST", f"/api/records/{key}/query", tenant,
                {"filter": filt, "sort": [], "cursor": None,
                 "limit": 1, "offset": None})
    return s, r.get("totalCount")


def p95(samples):
    samples = sorted(samples)
    return round(samples[min(len(samples) - 1, int(0.95 * len(samples)))], 2)


def create(tenant, key, data, business_key=None):
    return call("POST", f"/api/records/{key}/instances", tenant,
                {"typeKey": key, "clientId": None, "parentId": None,
                 "businessKey": business_key, "externalId": None,
                 "data": data})


def case_concurrent_and_tenant2():
    t1, t2 = f"qa-adv1-{RUN}", f"qa-adv2-{RUN}"
    key = f"qa_adv_hot_{RUN}"
    s, r = publish(t1, key, hot_fields())
    check("concurrent: publish tenant1", s in (200, 201), f"{s} {r}")
    seed_hot(t1, key, 200000, hn_mod=5)  # HN = 40000
    s, r = activate(t1, key)
    check("concurrent: kích hoạt registry", s == 200, f"{s} {r}")
    pending_at_start = sql("select count(*) from record_field_index where "
                           f"tenant_id='{t1}' and type_key='{key}' "
                           "and status='pending'")
    print(f"  pending lúc bắt đầu ghi đồng thời: {pending_at_start}",
          flush=True)

    def write_batch(n):
        out = []
        for i in range(25):
            code = f"CONC-{n}-{i}"
            s1, r1 = create(t1, key,
                            {"code": code, "branch": "HN",
                             "status_code": "OPEN", "region": "R1",
                             "channel": "web", "amount": "3.00",
                             "total": "4.00", "name": "Đồng thời"},
                            business_key=code)
            out.append(s1)
            if s1 in (200, 201) and i % 5 == 0:
                s2, _ = call("PUT",
                             f"/api/records/{key}/instances/{r1['id']}", t1,
                             {"rowVersion": r1["rowVersion"],
                              "data": {"code": code, "branch": "DN",
                                       "status_code": "OPEN",
                                       "region": "R1", "channel": "web",
                                       "amount": "5.00", "total": "4.00",
                                       "name": "Đồng thời sửa"}})
                out.append(s2)
        return out

    with concurrent.futures.ThreadPoolExecutor(8) as pool:
        codes = [c for batch in pool.map(write_batch, range(8))
                 for c in batch]
    check("concurrent: 200 create + 40 update lúc backfill đều qua",
          all(c in (200, 201) for c in codes),
          f"codes={ {c: codes.count(c) for c in set(codes)} }")
    counts = wait_ready(t1, key)
    check("concurrent: registry ready, không failed",
          "pending" not in counts and "failed" not in counts, counts)
    check("concurrent: slot mismatch = 0", mismatch(t1, key) == 0,
          mismatch(t1, key))
    # HN: 40000 seed + 200 tạo - 40 sửa sang DN = 40160
    s, total = query_total(t1, key,
                           {"field": "branch", "op": "eq", "value": "HN"})
    check("concurrent: total HN khớp kỳ vọng 40160", total == 40160,
          f"s={s} total={total}")

    # Tenant thứ hai nóng, cùng typeKey, HN = 100000/200000.
    s, r = publish(t2, key, hot_fields())
    check("tenant2: publish cùng typeKey", s in (200, 201), f"{s} {r}")
    seed_hot(t2, key, 200000, hn_mod=2, tag="adv2")
    s, r = activate(t2, key)
    check("tenant2: kích hoạt registry", s == 200, f"{s} {r}")
    counts2 = wait_ready(t2, key)
    check("tenant2: registry ready, không failed",
          "pending" not in counts2 and "failed" not in counts2, counts2)
    check("tenant2: slot mismatch = 0", mismatch(t2, key) == 0,
          mismatch(t2, key))
    # Chờ ensure chỉ mục sắp xếp xong (registry ready chưa gồm bước này).
    deadline = time.time() + 600
    while time.time() < deadline:
        missing = int(sql(f"""
            select count(*) from record_field_index f
            where f.tenant_id='{t2}' and f.type_key='{key}'
              and f.kind='promoted' and f.status='ready' and (
                f.index_name is null
                or not exists (select 1 from pg_class c join pg_index i
                  on i.indexrelid=c.oid and i.indisvalid
                  where c.relname = f.index_name || '_asc2')
                or not exists (select 1 from pg_class c join pg_index i
                  on i.indexrelid=c.oid and i.indisvalid
                  where c.relname = f.index_name || '_desc2'))"""))
        if missing == 0:
            break
        time.sleep(5)
    print(f"  tenant2 missing sort indexes sau chờ: {missing}", flush=True)
    times = []
    for _ in range(50):
        start = time.perf_counter()
        s, page = call("POST", f"/api/records/{key}/query", t2,
                       {"filter": {"field": "branch", "op": "eq",
                                   "value": "HN"},
                        "sort": [{"field": "amount", "ascending": False}],
                        "cursor": None, "limit": 50, "offset": None})
        times.append((time.perf_counter() - start) * 1000)
    list_p95 = p95(times)
    check("tenant2: list p95 < 300ms", s == 200 and list_p95 < 300,
          f"p95={list_p95} s={s}")
    check("tenant2: total HN = 100000, không rò tenant1",
          page.get("totalCount") == 100000,
          f"total={page.get('totalCount')}")
    s, total1 = query_total(t1, key,
                            {"field": "branch", "op": "eq", "value": "HN"})
    check("tenant2: total tenant1 vẫn 40160 sau tenant2 nóng",
          total1 == 40160, f"total1={total1}")
    print(json.dumps({"tenant2_list_p95_ms": list_p95,
                      "pending_at_concurrent_start": pending_at_start}),
          flush=True)


def case_demote_rename():
    t = f"qa-advd-{RUN}"
    key = f"qa_adv_demote_{RUN}"
    fields = [field("code", "string", required=True, unique=True,
                    indexed=True)] + \
             [field(f"m{i}", aggregatable=True) for i in range(4)]
    s, r = publish(t, key, fields)
    check("demote: publish 4 aggregatable (đầy NUM)", s in (200, 201),
          f"{s} {r}")
    for i in range(20):
        create(t, key, {"code": f"D-{i}", "m0": "1", "m1": "2",
                        "m2": "3", "m3": "4"}, business_key=f"D-{i}")
    activate(t, key)
    counts = wait_ready(t, key)
    check("demote: registry ready", "failed" not in counts, counts)
    # v2: demote m3; v3: thêm m4 aggregatable — slot m3 phải thu hồi.
    fields2 = [field("code", "string", required=True, unique=True,
                     indexed=True),
               field("m0", aggregatable=True), field("m1", aggregatable=True),
               field("m2", aggregatable=True), field("m3")]
    s, r = publish(t, key, fields2)
    check("demote: publish v2 bỏ aggregatable m3", s in (200, 201),
          f"{s} {r}")
    fields3 = fields2 + [field("m4", aggregatable=True)]
    s, r = publish(t, key, fields3)
    check("demote: publish v3 thêm m4 aggregatable", s in (200, 201),
          f"{s} {r}")
    s, r = create(t, key, {"code": "D-new", "m0": "1", "m1": "2",
                           "m2": "3", "m3": "4", "m4": "9"},
                  business_key="D-new")
    check("demote: ghi bản ghi có m4 sau demote", s in (200, 201),
          f"{s} {r}")
    s, r = activate(t, key)
    check("demote: query sau thêm m4 không lỗi trần slot chết",
          s == 200, f"{s} {r}")
    counts = wait_ready(t, key)
    reg = sql("select field_key || ':' || kind || ':' || coalesce(slot,'-')"
              " || ':' || status from record_field_index where "
              f"tenant_id='{t}' and type_key='{key}' order by field_key")
    print("  registry demote:\n   " + reg.replace("\n", "\n   "), flush=True)
    check("demote: registry không pending/failed",
          "pending" not in counts and "failed" not in counts, counts)
    check("demote: slot mismatch = 0", mismatch(t, key) == 0,
          mismatch(t, key))
    s, r = call("POST", f"/api/records/{key}/aggregate", t,
                {"groupByField": "code",
                 "measures": [{"function": "SUM", "field": "m4"},
                              {"function": "SUM", "field": "m0"}],
                 "filter": None})
    check("demote: aggregate m4+m0 chạy được", s == 200, f"{s} {r}")
    print(f"  aggregate demote: {r}", flush=True)

    # Đổi tên khi đã có instance: breaking, publish phải từ chối rõ.
    key2 = f"qa_adv_rename_{RUN}"
    s, r = publish(t, key2, hot_fields())
    create(t, key2, {"code": "R-1", "branch": "HN", "amount": "1",
                     "total": "2"}, business_key="R-1")
    activate(t, key2)
    wait_ready(t, key2)
    renamed = [field("code", "string", required=True, unique=True,
                     indexed=True),
               field("branch2", "string", indexed=True),
               field("status_code", "string", indexed=True),
               field("region", "string", indexed=True),
               field("channel", "string", indexed=True),
               field("amount", aggregatable=True),
               field("total", aggregatable=True),
               field("name", "string", searchable=True)]
    s, r = publish(t, key2, renamed)
    check("rename có instance: publish bị từ chối breaking rõ",
          s >= 400, f"{s} {r}")
    s, total = query_total(t, key2,
                           {"field": "branch", "op": "eq", "value": "HN"})
    check("rename bị từ chối: định nghĩa cũ vẫn truy vấn đúng",
          s == 200 and total == 1, f"s={s} total={total}")
    check("rename bị từ chối: mismatch = 0", mismatch(t, key2) == 0,
          mismatch(t, key2))


def case_transition():
    t = f"qa-advt-{RUN}"
    key = f"qa_adv_trans_{RUN}"
    transitions = [
        {"name": "approve", "fromStatuses": ["DRAFT"],
         "toStatus": "APPROVED", "guardExpression": "total > 0",
         "labels": {"vi": "Duyệt"}},
        {"name": "cancel", "fromStatuses": ["DRAFT", "APPROVED"],
         "toStatus": "CANCELLED", "guardExpression": None,
         "labels": {"vi": "Huỷ"}}]
    fields = [field("code", "string", required=True, unique=True,
                    indexed=True),
              field("total", aggregatable=True)]
    s, r = publish(t, key, fields, transitions=transitions,
                   initial="DRAFT")
    check("transition: publish định nghĩa có cạnh", s in (200, 201),
          f"{s} {r}")

    def trans(tenant, rid, name, rv):
        return call("POST",
                    f"/api/records/{key}/instances/{rid}/transitions/{name}",
                    tenant, {"rowVersion": rv})

    s, rec = create(t, key, {"code": "T-1", "total": "10"},
                    business_key="T-1")
    rid, rv = rec.get("id"), rec.get("rowVersion")
    check("transition: tạo bản ghi DRAFT", s in (200, 201) and rid,
          f"{s} {rec}")
    s, r = trans(t, rid, "approve", rv)
    check("transition: approve happy -> APPROVED",
          s == 200 and r.get("status") == "APPROVED", f"{s} {r}")
    rv2 = r.get("rowVersion")
    if rv2 is None:
        _, cur = call("GET", f"/api/records/{key}/instances/{rid}", t)
        rv2 = cur.get("rowVersion")
    s, r = trans(t, rid, "approve", rv2)
    check("transition: approve lại sai trạng thái nguồn bị chặn",
          s >= 400, f"{s} {r}")
    s, r = trans(t, rid, "cancel", rv)
    check("transition: rowVersion cũ bị chặn", s >= 400, f"{s} {r}")
    s, r = trans(t, rid, "khong_co", rv2)
    check("transition: cạnh không khai bị chặn rõ", s >= 400, f"{s} {r}")
    s, r = trans(f"qa-advt-other-{RUN}", rid, "cancel", rv2)
    check("transition: tenant chéo 404/403", s in (403, 404), f"{s} {r}")
    # Guard false
    s, rec2 = create(t, key, {"code": "T-2", "total": "0"},
                     business_key="T-2")
    s, r = trans(t, rec2.get("id"), "approve", rec2.get("rowVersion"))
    check("transition: guard total>0 chặn khi total=0", s >= 400,
          f"{s} {r}")
    s, got = call("GET", f"/api/records/{key}/instances/{rec2.get('id')}",
                  t)
    check("transition: guard chặn thì trạng thái giữ DRAFT",
          got.get("status") == "DRAFT", f"{got.get('status')}")
    # Race hai luồng cùng rowVersion
    s, rec3 = create(t, key, {"code": "T-3", "total": "5"},
                     business_key="T-3")
    with concurrent.futures.ThreadPoolExecutor(2) as pool:
        codes = sorted(pool.map(
            lambda _: trans(t, rec3.get("id"), "approve",
                            rec3.get("rowVersion"))[0], range(2)))
    check("transition: race duyệt đôi đúng một thắng",
          sum(1 for c in codes if c == 200) == 1, codes)
    s, hist = call("GET", f"/api/records/{key}/instances/{rid}/history", t)
    hist_text = json.dumps(hist, ensure_ascii=False)
    check("transition: history có TRANSITIONED",
          s == 200 and "TRANSITIONED" in hist_text, f"{s} {hist_text[:300]}")


def kill_setup():
    state = os.environ["QA_KILL_STATE"]
    t, key = f"qa-advk-{RUN}", f"qa_adv_kill_{RUN}"
    s, r = publish(t, key, hot_fields())
    assert s in (200, 201), (s, r)
    seed_hot(t, key, 500000, hn_mod=5, tag="kill")
    s, r = activate(t, key)
    assert s == 200, (s, r)
    with open(state, "w") as fh:
        json.dump({"tenant": t, "key": key, "run": RUN}, fh)
    print(json.dumps({"kill_setup": "ok", "tenant": t, "key": key}))


def kill_verify():
    with open(os.environ["QA_KILL_STATE"]) as fh:
        st = json.load(fh)
    t, key = st["tenant"], st["key"]
    counts = wait_ready(t, key, timeout=1200)
    # Chờ ensure chỉ mục sắp xếp + không còn CREATE INDEX đang chạy:
    # chỉ mục đang xây dở có indisvalid=false, đo lúc đó là đo nhầm.
    deadline = time.time() + 900
    while time.time() < deadline:
        missing = int(sql(f"""
            select count(*) from record_field_index f
            where f.tenant_id='{t}' and f.type_key='{key}'
              and f.kind='promoted' and f.status='ready' and (
                f.index_name is null
                or not exists (select 1 from pg_class c join pg_index i
                  on i.indexrelid=c.oid and i.indisvalid
                  where c.relname = f.index_name || '_asc2')
                or not exists (select 1 from pg_class c join pg_index i
                  on i.indexrelid=c.oid and i.indisvalid
                  where c.relname = f.index_name || '_desc2'))"""))
        building = int(sql("select count(*) from "
                           "pg_stat_progress_create_index"))
        if missing == 0 and building == 0:
            break
        time.sleep(5)
    print(f"  kill-verify missing={missing} building={building}",
          flush=True)
    check("kill-worker: registry về ready sau restart, không failed",
          "pending" not in counts and "failed" not in counts, counts)
    invalid = int(sql("select count(*) from pg_index where not indisvalid"))
    check("kill-worker: INVALID cuối = 0", invalid == 0, invalid)
    check("kill-worker: slot mismatch = 0", mismatch(t, key) == 0,
          mismatch(t, key))
    s, total = query_total(t, key,
                           {"field": "branch", "op": "eq", "value": "HN"})
    check("kill-worker: total HN = 100000", total == 100000,
          f"s={s} total={total}")
    reg = sql("select field_key || ':' || kind || ':' || status || ':' || "
              "coalesce(index_name,'-') from record_field_index where "
              f"tenant_id='{t}' and type_key='{key}' order by field_key")
    print("  registry kill:\n   " + reg.replace("\n", "\n   "), flush=True)


def main():
    mode = sys.argv[1] if len(sys.argv) > 1 else "main"
    if mode == "kill-setup":
        kill_setup()
        return 0
    if mode == "kill-verify":
        kill_verify()
    else:
        case_concurrent_and_tenant2()
        case_demote_rename()
        case_transition()
    summary = {v: sum(1 for r in RESULTS if r["verdict"] == v)
               for v in ("PASS", "FAIL")}
    print(json.dumps({"mode": mode, "run": RUN, **summary,
                      "results": RESULTS}, ensure_ascii=False))
    return 1 if summary["FAIL"] else 0


if __name__ == "__main__":
    sys.exit(main())
