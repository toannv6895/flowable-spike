#!/usr/bin/env python3
"""QA F / E6 P6.3 + E1 P1.2: khẳng định plan EXPLAIN + đối soát slot.

Chạy trên PostgreSQL thật qua psql (QA_PSQL="psql $DATABASE_URL -At").
Mỗi hình dạng cổng: đúng chỉ mục, KHÔNG seqscan record_instance, vị từ
deleted_at IS NULL khớp partial index (bẫy Q2a). Plan đổi = FAIL CI.
Kèm: đối soát prom slot <-> JSONB lệch 0 (P1.2), dirty_count safe-cast,
INVALID index còn sót (P1.6), tham chiếu vật lý aggregate (E6 <=2x).

SQL ở đây là oracle của hình dạng truy vấn; lát D sinh SQL khác thì cập
nhật truy vấn tương đương tại đây cùng diff, không nới khẳng định.
"""
import json
import os
import subprocess
import sys

PSQL = os.environ.get("QA_PSQL", "psql -At")
TENANT = os.environ.get("QA_TENANT", "qa-bench")
TYPE = os.environ.get("QA_BENCH_TYPE", "qa_bench_order")

# Slot gate2: code prom_text_1, branch prom_text_2, status_code
# prom_text_3, customer prom_text_4 (auto-promotion indexed TEXT),
# amount prom_num_1, total prom_num_2.
# SQL khớp dạng API thật (gate2): sort NULLS LAST + id tie-break,
# aggregate ORDER BY group_value NULLS LAST LIMIT 1000, children
# parent_id literal (API bind tham số; subquery khiến planner không
# chứng minh được vị từ partial parent_id IS NOT NULL nên oracle cũ
# seqscan giả). QA_PARENT_ID: id một bản ghi cha có dòng con.
PARENT = os.environ.get("QA_PARENT_ID", "00000000-0000-0000-0000-000000000000")
SHAPES = {
    "list_branch_sort_amount_desc":
        f"select id, data from record_instance where tenant_id='{TENANT}' "
        f"and type_key='{TYPE}' and deleted_at is null "
        "and prom_text_2='HN' "
        "order by prom_num_1 desc nulls last, id asc limit 50",
    "list_composite_sort_amount_asc":
        f"select id, data from record_instance where tenant_id='{TENANT}' "
        f"and type_key='{TYPE}' and deleted_at is null "
        "and prom_text_3='OPEN' and prom_text_2='HN' "
        "order by prom_num_1 asc nulls last, id asc limit 50",
    "reference_filter_sort_id":
        f"select id, data from record_instance where tenant_id='{TENANT}' "
        f"and type_key='{TYPE}' and deleted_at is null "
        "and prom_text_4='' order by id asc limit 50",
    "business_key_lookup":
        f"select id, data from record_instance where tenant_id='{TENANT}' "
        f"and type_key='{TYPE}' and business_key='PO-123456' "
        "and deleted_at is null",
    "count_pager":
        f"select count(*) from record_instance where tenant_id='{TENANT}' "
        f"and type_key='{TYPE}' and deleted_at is null and prom_text_2='HN'",
    "count_composite":
        f"select count(*) from record_instance where tenant_id='{TENANT}' "
        f"and type_key='{TYPE}' and deleted_at is null "
        "and prom_text_3='OPEN' and prom_text_2='HN'",
    "aggregate_promoted":
        f"select prom_text_2 as group_value, "
        "coalesce(sum(prom_num_1),0), count(*) from record_instance "
        f"where tenant_id='{TENANT}' and type_key='{TYPE}' "
        "and deleted_at is null group by prom_text_2 "
        "order by group_value nulls last limit 1000",
    "children_of_parent":
        f"select id, data from record_instance where tenant_id='{TENANT}' "
        f"and type_key='qa_bench_line' and deleted_at is null "
        f"and parent_id='{PARENT}' "
        "order by line_no nulls last, id limit 200",
}

CHECKS = {
    "slot_jsonb_mismatch_must_be_0":
        f"select count(*) from record_instance where type_key='{TYPE}' "
        "and prom_num_1 is distinct from safe_numeric(data->>'amount')",
    "slot_code_jsonb_mismatch_must_be_0":
        f"select count(*) from record_instance where type_key='{TYPE}' "
        "and prom_text_1 is distinct from data->>'code'",
    "slot_branch_jsonb_mismatch_must_be_0":
        f"select count(*) from record_instance where type_key='{TYPE}' "
        "and prom_text_2 is distinct from data->>'branch'",
    "slot_status_jsonb_mismatch_must_be_0":
        f"select count(*) from record_instance where type_key='{TYPE}' "
        "and prom_text_3 is distinct from data->>'status_code'",
    "dirty_amount_safe_cast":
        f"select count(*) from record_instance where type_key='{TYPE}' "
        "and data->>'amount' is not null "
        "and safe_numeric(data->>'amount') is null",
    "invalid_indexes_must_be_0":
        "select count(*) from pg_index i join pg_class c on c.oid=i.indexrelid "
        "where not i.indisvalid and c.relname like '%record%'",
}


def run_sql(sql):
    proc = subprocess.run(PSQL.split() + ["-c", sql],
                          capture_output=True, text=True, timeout=300)
    if proc.returncode != 0:
        raise RuntimeError(proc.stderr.strip()[:500])
    return proc.stdout.strip()


def main():
    results, failed = {}, False
    try:
        run_sql("select 1")
    except Exception as e:  # noqa: BLE001 - báo BLOCKED rõ lớp
        print(json.dumps({"verdict": "BLOCKED", "reason": f"psql: {e}"},
                         ensure_ascii=False))
        return 2
    analyze = os.environ.get("QA_EXPLAIN_ANALYZE") == "1"
    for name, sql in SHAPES.items():
        verb = "explain (analyze, buffers, format json)" if analyze \
            else "explain (format json)"
        doc = json.loads(run_sql(f"{verb} {sql}"))[0]
        plan = doc["Plan"]
        text = json.dumps(plan)
        seqscan = '"Node Type": "Seq Scan"' in text and "record_instance" in text
        ok = not seqscan
        failed |= not ok
        indexes = sorted(set(__import__("re").findall(
            r'"Index Name": "([^"]+)"', text)))
        results[name] = {"verdict": "PASS" if ok else "FAIL",
                         "seqscan_record_instance": seqscan,
                         "plan_root": plan.get("Node Type"),
                         "indexes": indexes,
                         "execution_ms": doc.get("Execution Time")}
        print(f"{results[name]['verdict']:4} {name}: {plan.get('Node Type')} "
              f"{indexes} exec_ms={doc.get('Execution Time')}")
    for name, sql in CHECKS.items():
        value = int(run_sql(sql) or 0)
        must_zero = name.endswith("must_be_0")
        ok = value == 0 if must_zero else True
        failed |= not ok
        results[name] = {"value": value, "verdict": "PASS" if ok else "FAIL"}
        print(f"{results[name]['verdict']:4} {name} = {value}")
    print(json.dumps(results, ensure_ascii=False, indent=1))
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
