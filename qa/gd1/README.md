# QA F độc lập — cổng nghiệm thu core generic GĐ1

Thư mục test riêng của lát F (checklist `docs/core-generic/gd1-checklist.md`):
không sửa code sản phẩm, không sửa `contracts/`/`tools/arch/`/baseline
(integrator sở hữu). Báo cáo: `docs/core-generic/gd1-qaF.md`.
Kịch bản đầy đủ P1.1–P6.5 + rollback drill: `scenarios.md`.

## Chạy ngay (không cần Java/Postgres/server)

```bash
cd qa/gd1
python3 corpus_expand.py            # sinh 135 ca mở rộng, oracle Python
python3 corpus_check.py             # toàn vẹn corpus hợp đồng + khoảng trống
python3 fuzz_gen.py --count 10000 > results/fuzz-10000.jsonl
node js_corpus_runner.mjs --module <evaluator.mjs> --adapter spike \
  results/fuzz-10000.jsonl > results/fuzz-js.jsonl
python3 fuzz_compare.py results/fuzz-10000.jsonl results/fuzz-js.jsonl
python3 consumer_inventory.py       # P3.1 kiểm kê tĩnh consumer API cũ
python3 differential_qf85ii.py static   # P2.6/P5.1 phần fixture qf85ii
python3 dirty_corpus.py --out results/dirty.json   # P5.2 corpus bẩn+manifest
./arch_gate_qa.sh --static          # check-index + DAG + V32 + credential
```

## Chạy khi dev xong (EC2: Java/Maven/PostgreSQL thật, một heavy job)

```bash
./arch_gate_qa.sh                   # + arch-gate đầy đủ
QA_BASE_URL=http://localhost:8080 python3 http_probe.py --expect-ready
# benchmark: publish qa_bench_order/qa_bench_line qua API, seed, rồi đo
psql "$DATABASE_URL" -f seed_1m.sql
QA_BASE_URL=... python3 bench_list.py --rounds 3 --samples 100 \
  --label benchmark-8vcpu-warm --physical-agg-ms <tham chiếu vật lý>
QA_PSQL="psql $DATABASE_URL -At" python3 explain_check.py
QA_DRYRUN_URL=... python3 dirty_corpus.py --check
QA_BASE_OLD=... QA_BASE_NEW=... python3 differential_qf85ii.py http requests.jsonl
python3 checksum.py records.json    # checksum chuẩn hoá cho rollback drill
```

Verdict: PASS / FAIL / BLOCKED tách riêng; BLOCKED không phải PASS.
`--expect-ready` biến BLOCKED thành FAIL khi lát dev tuyên bố xong.
Số đo ghi cấu hình máy/DB/build, hạt giống cố định, 3 vòng lấy xấu nhất.
