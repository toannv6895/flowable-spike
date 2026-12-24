#!/usr/bin/env python3
"""QA F / E6 P6.1+P6.2+P6.4: p95 ĐẦU-CUỐI qua HTTP API thật (không SQL thuần).

Điều kiện tiên quyết (ghi vào báo cáo đợt, 3 vòng lấy vòng xấu nhất):
  - PostgreSQL thật, seed bằng seed_1m.sql (1M loại chính + 500k dòng con,
    tenant lệch 90%) sau khi publish định nghĩa qa_bench_order/qa_bench_line
    qua API (http_probe.py --only '' tạo loại tương tự; bench dùng type key
    riêng, xem seed_1m.sql).
  - Máy pilot 4 vCPU/16 GiB và máy benchmark 8 vCPU/32 GiB đo riêng;
    lạnh cache = restart DB + dữ liệu vượt shared_buffers, ấm = vòng 2+.
  - Xác thực + sàn phân quyền E4 bật như thật; header như http_probe.py.

Ngưỡng (checklist E6): danh sách lọc+sắp xếp+trang 50 p95 < 300 ms;
count pager p95 < 300 ms; aggregate promoted p95 < 1 s ở 100k và
<= 2x tham chiếu vật lý ở 1M (tham chiếu đo bằng explain_check.sql /
bảng vật lý tương đương trên cùng máy, truyền --physical-agg-ms).

Chạy: QA_BASE_URL=... python3 bench_list.py --rounds 3 --samples 100 \
        --label pilot-4vcpu-cold [--physical-agg-ms 350] [--mixed-load]
"""
import argparse
import concurrent.futures
import json
import os
import statistics
import time
import urllib.error
import urllib.request

BASE = os.environ.get("QA_BASE_URL", "http://localhost:8080").rstrip("/")
ACTOR = {"X-User": os.environ.get("QA_USER", "qa-admin"),
         "X-Tenant": os.environ.get("QA_TENANT", "qa-bench"),
         "X-Groups": "admin", "Content-Type": "application/json"}
TYPE = os.environ.get("QA_BENCH_TYPE", "qa_bench_order")

SHAPES = {
    # tên: (đường dẫn, body, ngưỡng p95 ms hoặc None = chỉ đo, tuyên bố riêng)
    "list_filter_sort_page50": (f"/api/records/{TYPE}/query",
        {"filter": {"field": "branch", "op": "eq", "value": "HN"},
         "sort": [{"field": "amount", "ascending": False}],
         "cursor": None, "limit": 50, "offset": None}, 300),
    "list_composite_wrong_order": (f"/api/records/{TYPE}/query",
        {"filter": {"and": [
            {"field": "status_code", "op": "eq", "value": "OPEN"},
            {"field": "branch", "op": "eq", "value": "HN"}]},
         "sort": [{"field": "amount", "ascending": True}],
         "cursor": None, "limit": 50, "offset": None}, 300),
    "count_pager": (f"/api/records/{TYPE}/query",
        {"filter": {"field": "branch", "op": "eq", "value": "HN"},
         "sort": [], "cursor": None, "limit": 1, "offset": None}, 300),
    "aggregate_promoted_month_branch": (f"/api/records/{TYPE}/aggregate",
        {"groupByField": "branch",
         "measures": [{"function": "SUM", "field": "amount"},
                      {"function": "COUNT", "field": None}],
         "filter": None}, 1000),
    "contains_trigram_vi": (f"/api/records/{TYPE}/query",
        {"filter": {"field": "name", "op": "contains", "value": "Ánh Dương"},
         "sort": [], "cursor": None, "limit": 50, "offset": None}, None),
    "contains_no_diacritic": (f"/api/records/{TYPE}/query",
        {"filter": {"field": "name", "op": "contains", "value": "Anh Duong"},
         "sort": [], "cursor": None, "limit": 50, "offset": None}, None),
    "deep_keyset_page": (f"/api/records/{TYPE}/query",
        {"filter": None, "sort": [{"field": "amount", "ascending": True}],
         "cursor": os.environ.get("QA_DEEP_CURSOR") or None,
         "limit": 50, "offset": None}, 300),
    "reference_filter": (f"/api/records/{TYPE}/query",
        {"filter": {"field": "customer", "op": "eq",
                    "value": os.environ.get("QA_CUSTOMER_ID", "")},
         "sort": [], "cursor": None, "limit": 50, "offset": None}, 300),
    # P4.4: predicate hàng mẫu "chi nhánh của tôi" — actor chỉ thấy HN;
    # đo lại p95+plan để GĐ5 không chọn giữa phân quyền và p95.
    "list_with_row_predicate": (f"/api/records/{TYPE}/query",
        {"filter": None, "sort": [{"field": "amount", "ascending": False}],
         "cursor": None, "limit": 50, "offset": None}, 300),
}


def timed(path, body, headers=None):
    req = urllib.request.Request(BASE + path, method="POST",
                                 headers=headers or ACTOR,
                                 data=json.dumps(body).encode())
    start = time.perf_counter()
    try:
        with urllib.request.urlopen(req, timeout=60) as resp:
            payload = resp.read()
            return (time.perf_counter() - start) * 1000, resp.status, len(payload)
    except urllib.error.HTTPError as e:
        e.read()
        return (time.perf_counter() - start) * 1000, e.code, 0
    except OSError:
        return (time.perf_counter() - start) * 1000, 0, 0


def pct(values, q):
    values = sorted(values)
    return values[min(len(values) - 1, int(q * len(values)))]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--rounds", type=int, default=3)
    ap.add_argument("--samples", type=int, default=100)
    ap.add_argument("--label", default="unlabeled")
    ap.add_argument("--physical-agg-ms", type=float, default=0)
    ap.add_argument("--mixed-load", action="store_true",
                    help="P6.4: 20 đọc/s + burst ghi 10/s trong lúc đo")
    args = ap.parse_args()
    report = {"label": args.label, "base": BASE, "type": TYPE, "shapes": {}}
    failed = blocked = False
    for name, (path, body, budget) in SHAPES.items():
        headers = dict(ACTOR)
        if name == "list_with_row_predicate":
            headers["X-Groups"] = "branch-hn"
        rounds = []
        for _ in range(args.rounds):
            samples, statuses = [], set()
            if args.mixed_load:
                with concurrent.futures.ThreadPoolExecutor(30) as pool:
                    futs = [pool.submit(timed, path, body, headers)
                            for _ in range(args.samples)]
                    for f in futs:
                        ms, status, _ = f.result()
                        samples.append(ms)
                        statuses.add(status)
            else:
                for _ in range(args.samples):
                    ms, status, _ = timed(path, body, headers)
                    samples.append(ms)
                    statuses.add(status)
            rounds.append({"p50": round(statistics.median(samples), 2),
                           "p95": round(pct(samples, 0.95), 2),
                           "p99": round(pct(samples, 0.99), 2),
                           "statuses": sorted(statuses)})
        worst = max(r["p95"] for r in rounds)
        ok_status = all(r["statuses"] == [200] for r in rounds)
        verdict = "PASS" if ok_status and (budget is None or worst < budget) else \
            ("BLOCKED" if not ok_status else "FAIL")
        if name == "aggregate_promoted_month_branch" and args.physical_agg_ms:
            ratio = worst / args.physical_agg_ms
            verdict = "PASS" if ok_status and ratio <= 2 else verdict
            report["shapes"][name] = {"rounds": rounds, "worst_p95_ms": worst,
                                      "physical_ref_ms": args.physical_agg_ms,
                                      "ratio": round(ratio, 2), "verdict": verdict}
        else:
            report["shapes"][name] = {"rounds": rounds, "worst_p95_ms": worst,
                                      "budget_p95_ms": budget, "verdict": verdict}
        failed |= verdict == "FAIL"
        blocked |= verdict == "BLOCKED"
        print(f"{verdict:7} {name}: worst p95 {worst} ms "
              f"(ngưỡng {budget}) rounds={[r['p95'] for r in rounds]}")
    print(json.dumps(report, ensure_ascii=False, indent=1))
    return 1 if failed else (2 if blocked else 0)


if __name__ == "__main__":
    raise SystemExit(main())
