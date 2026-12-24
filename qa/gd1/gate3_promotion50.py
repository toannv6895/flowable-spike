#!/usr/bin/env python3
"""Gate3 E1 P1.1 + P4.4: trần promotion 50 loại + predicate hàng mẫu.

50 loại x 5 trường indexed TEXT (code unique + branch/status/region/
channel) + 2 aggregatable + 1 searchable; seed SQL JSONB 2.000 dòng/loại
(slot NULL) trước khi registry chạy, kích hoạt query từng loại, đo thời
gian registry ready, số chỉ mục/kích thước trên bảng chung, lệch slot,
p95 query loại nóng, độ trễ ghi sau promotion. Trần slot TEXT=4: trường
indexed thứ 5 phải rơi xuống chỉ mục biểu thức, không lỗi; loại thứ 51
với 5 aggregatable (vượt trần NUM=4) phải lỗi rõ.

P4.4: predicate mẫu branch='HN' AND vào list/count/aggregate trên loại
nóng, đối chiếu total với SQL và p95 so với không predicate. Đây là đo
chi phí hình dạng, KHÔNG phải ép phân quyền (chưa có policy hàng).

Chạy: QA_BASE_URL=... QA_PSQL="psql <url> -At" python3 gate3_promotion50.py

Ngưỡng đăng ký trước: docs/core-generic/gd1-promotion50-thresholds.md
(mismatch/INVALID/pending/failed/thiếu chỉ mục sắp xếp = 0;
list/count/predicate p95 < 300ms; aggregate p95 < 1s và <= 2x SQL
vật lý; write p95 <= 3x baseline 1 loại qua QA_P50_WRITE_BASELINE_MS).
QA_P50_TYPES=1 chạy baseline 1 loại trên DB tươi.
"""
import json
import os
import statistics
import subprocess
import sys
import time
import urllib.error
import urllib.request
import uuid

BASE = os.environ.get("QA_BASE_URL", "http://localhost:18082").rstrip("/")
PSQL = os.environ.get("QA_PSQL", "psql -At")
RUN = uuid.uuid4().hex[:6]
TENANT = f"qa-p50-{RUN}"
HEADERS = {"X-User": "qa-admin", "X-Tenant": TENANT, "X-Groups": "admin",
           "Content-Type": "application/json"}
TYPES = int(os.environ.get("QA_P50_TYPES", "50"))
ROWS_PER_TYPE = 2000
HOT_ROWS = int(os.environ.get("QA_P50_HOT_ROWS", "200000"))


def call(method, path, body=None, headers=None):
    req = urllib.request.Request(
        BASE + path, method=method, headers=headers or HEADERS,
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
    assert s in (200, 201), (type_key, s, r)
    s, r = call("POST", f"/api/records/definitions/{type_key}/publish", {})
    assert s in (200, 201), (type_key, s, r)


def type_fields():
    return [
        field("code", "string", required=True, unique=True, indexed=True),
        field("branch", "string", indexed=True),
        field("status_code", "string", indexed=True),
        field("region", "string", indexed=True),
        field("channel", "string", indexed=True),
        field("amount", aggregatable=True),
        field("total", aggregatable=True),
        field("name", "string", searchable=True)]


def p95(samples):
    samples = sorted(samples)
    return round(samples[min(len(samples) - 1, int(0.95 * len(samples)))], 2)


def timed_query(type_key, body, rounds=3, samples=50):
    worst = 0
    last = None
    for _ in range(rounds):
        times = []
        for _ in range(samples):
            start = time.perf_counter()
            s, r = call("POST", f"/api/records/{type_key}/query", body)
            times.append((time.perf_counter() - start) * 1000)
            assert s == 200, (s, r)
            last = r
        worst = max(worst, p95(times))
    return worst, last


def main():
    keys = [f"qa_p50_{RUN}_{i:02d}" for i in range(TYPES)]
    t0 = time.perf_counter()
    for key in keys:
        publish(key, type_fields())
    publish_seconds = round(time.perf_counter() - t0, 2)
    # Seed JSONB thẳng, slot NULL: backfill phải điền.
    for n, key in enumerate(keys):
        sql(f"""
        insert into record_instance
          (id, tenant_id, type_key, type_version, business_key, status, data,
           source, created_at, created_by, updated_at, updated_by)
        select md5('p50-{RUN}-{n}-' || i)::uuid, '{TENANT}', '{key}', 1,
          'PO-' || i, 'OPEN',
          jsonb_build_object(
            'code', 'PO-{n}-' || i,
            'branch', (array['HN','HCM','DN','HP','CT'])[1 + i % 5],
            'status_code', case when i % 3 = 0 then 'OPEN' else 'CLOSED' end,
            'region', 'R' || (i % 7),
            'channel', (array['web','store','partner'])[1 + i % 3],
            'amount', ((i % 10000) / 100.0)::text,
            'total', ((i % 10000) / 50.0)::text,
            'name', 'Khách hàng ' || i),
          'import', timestamptz '2026-01-01', 'qa-seed',
          timestamptz '2026-01-01', 'qa-seed'
        from generate_series(1, {ROWS_PER_TYPE}) as i""")
    # Loại nóng thêm 198k dòng (tổng 200k) để predicate P4.4 có quy mô.
    sql(f"""
    insert into record_instance
      (id, tenant_id, type_key, type_version, business_key, status, data,
       source, created_at, created_by, updated_at, updated_by)
    select md5('p50-{RUN}-hot-' || i)::uuid, '{TENANT}', '{keys[0]}', 1,
      'PO-' || i, 'OPEN',
      jsonb_build_object(
        'code', 'PO-0-' || i,
        'branch', (array['HN','HCM','DN','HP','CT'])[1 + i % 5],
        'status_code', case when i % 3 = 0 then 'OPEN' else 'CLOSED' end,
        'region', 'R' || (i % 7),
        'channel', (array['web','store','partner'])[1 + i % 3],
        'amount', ((i % 10000) / 100.0)::text,
        'total', ((i % 10000) / 50.0)::text,
        'name', 'Khách hàng ' || i),
      'import', timestamptz '2026-01-01', 'qa-seed',
      timestamptz '2026-01-01', 'qa-seed'
    from generate_series({ROWS_PER_TYPE + 1}, {HOT_ROWS}) as i""")
    # Kích hoạt registry từng loại rồi chờ ready toàn bộ.
    t0 = time.perf_counter()
    for key in keys:
        s, r = call("POST", f"/api/records/{key}/query",
                    {"filter": None, "sort": [], "cursor": None,
                     "limit": 1, "offset": None})
        assert s == 200, (key, s, r)
    deadline = time.time() + 1800
    while True:
        counts = sql(
            "select status || ':' || count(*) from record_field_index "
            f"where tenant_id='{TENANT}' group by status order by status")
        if "pending" not in counts and "failed" not in counts:
            break
        if time.time() > deadline:
            break
        time.sleep(5)
    registry_seconds = round(time.perf_counter() - t0, 2)
    # Chỉ mục sắp xếp promoted tạo ở ensureReadyIndexes sau khi ready:
    # chờ thêm tối đa 600s, đếm thiếu theo tên kỳ vọng (_asc/_desc).
    def missing_sort_indexes():
        return int(sql(f"""
            select count(*) from record_field_index f
            where f.tenant_id='{TENANT}' and f.kind='promoted'
              and f.status='ready' and (
                not exists (select 1 from pg_class c join pg_index i
                  on i.indexrelid=c.oid and i.indisvalid
                  where c.relname = f.index_name || '_asc2')
                or not exists (select 1 from pg_class c join pg_index i
                  on i.indexrelid=c.oid and i.indisvalid
                  where c.relname = f.index_name || '_desc2')
                or f.index_name is null)"""))
    t_idx = time.perf_counter()
    missing_idx = missing_sort_indexes()
    while missing_idx > 0 and time.perf_counter() - t_idx < 600:
        time.sleep(10)
        missing_idx = missing_sort_indexes()
    index_ensure_seconds = round(time.perf_counter() - t_idx, 2)
    registry = sql(
        "select kind || ':' || coalesce(slot,'-') || ':' || status || ':' "
        "|| count(*) from record_field_index "
        f"where tenant_id='{TENANT}' group by kind, slot, status "
        "order by kind, slot")
    indexes = sql(
        "select count(*) || '|' || pg_size_pretty(sum(pg_relation_size(indexrelid))) "
        "from pg_stat_user_indexes where relname='record_instance'")
    table_size = sql(
        "select pg_size_pretty(pg_total_relation_size('record_instance'))")
    invalid = sql("select count(*) from pg_index where not indisvalid")
    mismatch = sql(f"""
        select count(*) from record_instance r
        join record_field_index f
          on f.tenant_id=r.tenant_id and f.type_key=r.type_key
         and f.kind='promoted' and f.status='ready'
        where r.tenant_id='{TENANT}' and (
          (f.slot='prom_text_1' and r.prom_text_1 is distinct from r.data->>f.field_key) or
          (f.slot='prom_text_2' and r.prom_text_2 is distinct from r.data->>f.field_key) or
          (f.slot='prom_text_3' and r.prom_text_3 is distinct from r.data->>f.field_key) or
          (f.slot='prom_text_4' and r.prom_text_4 is distinct from r.data->>f.field_key) or
          (f.slot='prom_num_1' and r.prom_num_1 is distinct from safe_numeric(r.data->>f.field_key)) or
          (f.slot='prom_num_2' and r.prom_num_2 is distinct from safe_numeric(r.data->>f.field_key)))""")
    hot = keys[0]
    list_p95, page = timed_query(hot, {
        "filter": {"field": "branch", "op": "eq", "value": "HN"},
        "sort": [{"field": "amount", "ascending": False}],
        "cursor": None, "limit": 50, "offset": None})
    channel_p95, channel_page = timed_query(hot, {
        "filter": {"field": "channel", "op": "eq", "value": "web"},
        "sort": [], "cursor": None, "limit": 50, "offset": None})
    # P4.4 predicate mẫu: branch='HN' là predicate, status là lọc người dùng.
    pred_p95, pred_page = timed_query(hot, {
        "filter": {"and": [
            {"field": "branch", "op": "eq", "value": "HN"},
            {"field": "status_code", "op": "eq", "value": "OPEN"}]},
        "sort": [{"field": "amount", "ascending": False}],
        "cursor": None, "limit": 50, "offset": None})
    nopred_p95, _ = timed_query(hot, {
        "filter": {"field": "status_code", "op": "eq", "value": "OPEN"},
        "sort": [{"field": "amount", "ascending": False}],
        "cursor": None, "limit": 50, "offset": None})
    count_p95, count_page = timed_query(hot, {
        "filter": {"field": "branch", "op": "eq", "value": "HN"},
        "sort": [], "cursor": None, "limit": 1, "offset": None})
    # Aggregate groupBy branch + SUM amount; đối chiếu SQL vật lý trên slot.
    agg_body = {"groupByField": "branch",
                "measures": [{"function": "COUNT", "field": None},
                             {"function": "SUM", "field": "amount"}],
                "filter": None}
    agg_times, agg_resp = [], None
    for _ in range(3):
        round_times = []
        for _ in range(30):
            start = time.perf_counter()
            s_agg, agg_resp = call("POST", f"/api/records/{hot}/aggregate",
                                   agg_body)
            round_times.append((time.perf_counter() - start) * 1000)
            assert s_agg == 200, (s_agg, agg_resp)
        agg_times.append(p95(round_times))
    agg_p95 = max(agg_times)
    slot_branch = sql("select slot from record_field_index where "
                      f"tenant_id='{TENANT}' and type_key='{hot}' "
                      "and field_key='branch' and kind='promoted'")
    slot_amount = sql("select slot from record_field_index where "
                      f"tenant_id='{TENANT}' and type_key='{hot}' "
                      "and field_key='amount' and kind='promoted'")
    phys_sql = (f"select {slot_branch}, count(*), sum({slot_amount}) "
                f"from record_instance where tenant_id='{TENANT}' "
                f"and type_key='{hot}' and deleted_at is null "
                f"group by {slot_branch}")
    # Vật lý = Execution Time của EXPLAIN ANALYZE (không gồm spawn psql).
    phys_times = []
    for _ in range(30):
        out = sql("explain (analyze, format json) " + phys_sql)
        phys_times.append(json.loads(out)[0]["Execution Time"])
    phys_p95 = p95(phys_times)
    expected_pred = int(sql(
        "select count(*) from record_instance "
        f"where tenant_id='{TENANT}' and type_key='{hot}' "
        "and data->>'branch'='HN' and data->>'status_code'='OPEN'"))
    leak = sum(1 for item in pred_page.get("items", [])
               if item.get("data", {}).get("branch") != "HN")
    # Chờ worker yên hẳn trước đo ghi: chỉ mục đang tạo/drop nền
    # (unique, bản cũ) làm write p95 méo cả baseline lẫn 50 loại.
    deadline = time.time() + 600
    while time.time() < deadline:
        building = int(sql("select count(*) from "
                           "pg_stat_progress_create_index"))
        if building == 0:
            break
        time.sleep(5)
    time.sleep(5)
    # Ghi sau promotion: 100 create qua API, p95.
    write_times = []
    for i in range(100):
        start = time.perf_counter()
        s, r = call("POST", f"/api/records/{hot}/instances", {
            "typeKey": hot, "clientId": None, "parentId": None,
            "businessKey": f"NEW-{i}", "externalId": None,
            "data": {"code": f"NEW-{i}", "branch": "HN",
                     "status_code": "OPEN", "region": "R1",
                     "channel": "web", "amount": "1.00", "total": "2.00",
                     "name": "Mới"}})
        write_times.append((time.perf_counter() - start) * 1000)
        assert s in (200, 201), (s, r)
    # Trần bắt buộc: 5 aggregatable > 4 slot NUM phải lỗi rõ khi chạm registry.
    overflow_key = f"qa_p50_overflow_{RUN}"
    # Validator có thể chặn ngay lúc publish (400 nêu trần) — chặt hơn
    # chạm registry; cả hai đều là lỗi rõ. Ghi tầng bị chặn.
    over_body = {"tenantId": TENANT, "typeKey": overflow_key, "version": 0,
                 "status": "DRAFT", "dictionaryKey": None,
                 "fields": [field(f"m{i}", aggregatable=True)
                            for i in range(5)],
                 "allowedGroups": [], "initialStatus": "OPEN",
                 "contentHash": None, "labels": {"vi": overflow_key}}
    s_over, r_over = call("POST", "/api/records/definitions", over_body)
    over_stage = "create-definition"
    if s_over in (200, 201):
        s_over, r_over = call(
            "POST", f"/api/records/definitions/{overflow_key}/publish", {})
        over_stage = "publish"
    if s_over in (200, 201):
        s_over, r_over = call("POST", f"/api/records/{overflow_key}/query",
                              {"filter": None, "sort": [], "cursor": None,
                               "limit": 1, "offset": None})
        over_stage = "query-registry"
    report = {
        "tenant": TENANT, "types": TYPES, "rows_per_type": ROWS_PER_TYPE,
        "publish_seconds": publish_seconds,
        "registry_seconds": registry_seconds,
        "registry_status_counts": counts,
        "registry_by_kind_slot": registry.splitlines(),
        "record_instance_indexes_count_size": indexes,
        "record_instance_total_size": table_size,
        "invalid_indexes": int(invalid),
        "slot_mismatch_rows": int(mismatch),
        "hot_list_branch_p95_ms": list_p95,
        "hot_list_branch_total": page.get("totalCount"),
        "overflow_channel_expr_p95_ms": channel_p95,
        "overflow_channel_total": channel_page.get("totalCount"),
        "row_predicate_sample": {
            "pred_p95_ms": pred_p95, "nopred_p95_ms": nopred_p95,
            "total": pred_page.get("totalCount"),
            "expected_total_sql": expected_pred, "leak_in_page": leak},
        "write_p95_ms": p95(write_times),
        "count_p95_ms": count_p95,
        "count_total": count_page.get("totalCount"),
        "aggregate_p95_ms": agg_p95,
        "aggregate_physical_sql_p95_ms": phys_p95,
        "aggregate_ratio_vs_physical": round(agg_p95 / phys_p95, 3) if phys_p95 else None,
        "aggregate_rows": agg_resp.get("rows") if isinstance(agg_resp, dict) else agg_resp,
        "missing_promoted_sort_indexes": missing_idx,
        "index_ensure_seconds": index_ensure_seconds,
        "mandatory_overflow_status": s_over,
        "mandatory_overflow_body": str(r_over)[:300],
        "mandatory_overflow_stage": over_stage,
    }
    baseline = os.environ.get("QA_P50_WRITE_BASELINE_MS")
    write_p95 = p95(write_times)
    thresholds = {
        "mismatch_zero": int(mismatch) == 0,
        "invalid_zero": int(invalid) == 0,
        "registry_no_pending_failed": "failed" not in counts and "pending" not in counts,
        "missing_sort_indexes_zero": missing_idx == 0,
        "list_p95_lt_300": list_p95 < 300,
        "channel_p95_lt_300": channel_p95 < 300,
        "count_p95_lt_300": count_p95 < 300,
        "predicate_p95_lt_300": pred_p95 < 300,
        "predicate_total_leak": pred_page.get("totalCount") == expected_pred and leak == 0,
        "aggregate_p95_lt_1000": agg_p95 < 1000,
        "aggregate_le_2x_physical": phys_p95 > 0 and agg_p95 <= 2 * phys_p95,
        "write_le_3x_baseline": (baseline is not None
                                 and write_p95 <= 3 * float(baseline)),
        "mandatory_overflow_error": s_over >= 400,
    }
    report["write_baseline_ms"] = float(baseline) if baseline else None
    report["write_ratio_vs_baseline"] = (
        round(write_p95 / float(baseline), 3) if baseline else None)
    report["thresholds"] = thresholds
    # Baseline 1 loại tự nó không có baseline: verdict chỉ gồm phần còn lại.
    if TYPES == 1:
        thresholds.pop("write_le_3x_baseline")
    ok = all(thresholds.values())
    report["verdict"] = "PASS" if ok else "FAIL"
    print(json.dumps(report, ensure_ascii=False, indent=1))
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
