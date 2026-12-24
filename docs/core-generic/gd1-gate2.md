# GĐ1 core generic — cổng rút gọn gate2 (E6 + E1 + E3 phạm vi chạm)

Ngày 2026-12-24 (sáng ICT). Cây `~/workspace/flowable-core-generic`,
nền cổng trước `gd1-gate.md` (PARTIAL). Máy đo: EC2 gốc
`i-0ac01cee4ec1f310f` bị terminate từ ngoài lúc 19:07Z giữa vòng
đo; máy thay thế `i-010bf961e51da5d40` m6i.2xlarge 8 vCPU/32 GiB
riêng (load1 0,5–3,6), PostgreSQL 17 docker
(shared_buffers 1GB, work_mem 64MB), profile `dev,postgres`,
DB_POOL_MAX=30, seed 1M + 500k dòng con, tenant lệch 90%,
VACUUM ANALYZE trước bench, 3 vòng × 50 mẫu lấy p95 xấu nhất.
Máy thay thế đã terminate sau cổng; chi phí ước tính < 1 USD.

## Verdict: gate2 PASS phần E6/E1; GĐ1 tổng vẫn PARTIAL — chưa sẵn sàng GĐ2

| Hạng mục gate2 | Verdict | Số đo chính |
|---|---|---|
| E6 list/composite/reference p95 < 300ms ở 1M | PASS | list 26,3ms, composite 86,2ms, reference 4,4ms, count 18,0ms, deep keyset 56,6ms |
| E6 aggregate ≤ 2× vật lý | PASS | API 82,9ms vs bảng vật lý 87,4ms = 0,95× |
| E6 plan EXPLAIN | PASS | 8/8 shape không seqscan, mismatch slot 0, INVALID 0 |
| E1 backfill đua ghi | PASS | 200k seed trước registry, 10 writer API 27.440 PUT thành công trong lúc backfill, slot↔JSONB lệch 0 |
| E1 INVALID recovery | PASS | INVALID biểu thức dựng thật → worker drop + tạo lại valid; unique trùng → failed + không sót INVALID, sửa bẩn + reset → unique valid |
| E3 differential API cũ phạm vi chạm | BLOCKED một phần | http_probe 26/26 + legacy definitions/audit 200 + module test PASS; differential hai phía cũ/mới không chạy được vì máy gốc bị terminate và cây cũ `gd1gate-tree` mất theo máy |
| Ngữ nghĩa biểu thức | Ghi khuyến nghị, chờ Toàn chốt | Bảng dưới; chưa đóng băng spec |
| §8/arch | PASS | arch-gate PASS, module test expression/recordmodel/recordstore/dataobject BUILD SUCCESS, boot Flyway V1–V31 |

Chưa đóng GĐ1, không ghi sẵn sàng GĐ2: differential 565 endpoint
hai phía, P5.1 dữ liệu bẩn thật, row-predicate P4.4, 50 loại
promotion, telemetry/tiêu chí tắt API cũ và quyết định ngữ nghĩa
vẫn mở như `gd1-gate.md`.

## Chẩn đoán gốc và sửa E6

1. **Chỉ mục biểu thức JSONB không đi index-only scan** trên
   PostgreSQL 17 (biến `data` trong vị từ/groupBy không nằm trong
   chỉ mục) và selectivity biểu thức bị ước thấp ~60 lần
   (branch='HN' ước 4.669 dòng, thật 180.000): count/aggregate/
   composite quét heap từng dòng, aggregate SQL 1.248ms vs vật lý
   117ms ở vòng chẩn đoán. Sửa: **auto-promotion trường indexed
   kiểu TEXT** (chuỗi/enum/reference) khi còn slot, sau tầng bắt
   buộc aggregatable/unique; hết slot quay về chỉ mục biểu thức,
   không lỗi. Slot auto đóng băng như slot bắt buộc; version sau
   thêm trường bắt buộc mà hết slot sẽ lỗi rõ ở tầng bắt buộc.
2. **Sort NULLS LAST hai chiều**: mỗi trường promoted có hai chỉ
   mục `(tenant, type, slot ASC|DESC NULLS LAST, id)` INCLUDE slot
   số của trường aggregatable cùng loại (aggregate index-only).
   V31 bỏ 12 chỉ mục slot nền toàn bảng của V29 và thêm `id` vào
   chỉ mục dòng con. Chỉ mục biểu thức còn lại thành
   `(tenant, type, (expr), id)` v3, bỏ INCLUDE vô ích; worker tự
   nâng cấp chỉ mục cũ và tạo chỉ mục cho hàng ready từ trước.
3. **Reference filter + sort id** hết lật plan sang pkey nhờ `id`
   trailing (1.987ms → 4,4ms p95 API).
4. **Count/aggregate song song + custom plan**: `SET LOCAL
   max_parallel_workers_per_gather=4` (property
   `spike.recordstore.parallel-workers`, pilot 4 vCPU đặt 2) và
   `plan_cache_mode=force_custom_plan` trong giao dịch
   count/aggregate. Generic plan với tham số tenant/type ước sai
   selectivity và mất song song: aggregate API 67 → 166ms sau 5
   lần chạy, force custom plan giữ 82,9ms p95 bench.
5. **Unique index partial theo (tenant, loại)** sở hữu (`_uq2`,
   worker drop `_uq` cũ): unique toàn bảng trên slot dùng chung
   cấm trùng slot ở mọi loại khác và không tạo được khi loại khác
   có giá trị trùng (bắt được ở probe E1-C: amount trùng chặn
   unique của loại khác).

Giá phải trả, ghi rõ: mỗi trường promoted 2 chỉ mục ~107–122MB ở
1,5M dòng bảng chung (chỉ mục không partial theo loại, entry chứa
tenant/type/id), bảng bench tổng 2.306MB; tạo chỉ mục cho loại mới
trên bảng 1,9M dòng mất hàng chục giây mỗi chỉ mục và có thể
deadlock thoáng qua với autovacuum/ghi dài (worker single-flight
advisory lock + deadlock giữ pending thử lại, đã đo hồi phục).
Ngân sách chỉ mục G6.3 và partial-index theo loại là việc tiếp
theo trước pilot, không giấu trong số p95.

## Lỗi thật bắt được trong vòng gate2 (đã sửa + test/probe)

- Hai vòng worker cùng CREATE INDEX CONCURRENTLY deadlock, hàng
  `failed` vĩnh viễn → single-flight advisory lock + lỗi thoáng
  qua (40P01/40001) giữ pending.
- CREATE INDEX CONCURRENTLY thất bại để lại INVALID index →
  ensure-index dọn INVALID ngay trong catch; vòng sau cũng drop
  INVALID còn sót do tiến trình chết.
- Đường ghi chỉ duy trì slot trường bắt buộc, slot auto-promotion
  trống ở bản ghi mới làm lọc mất dòng (http_probe bắt được) →
  duy trì mọi trường có slot trong registry. Bản ghi đã ghi trước
  bản sửa trong DB bench còn slot trống; sửa vận hành bằng reset
  registry `pending` để backfill lại.
- Import thẳng SQL bỏ qua slot khi registry đã ready cho kết quả
  lọc sai im lặng; seed bench nay điền slot như đường ghi API và
  explain_check đối soát mismatch branch/status. Import production
  phải qua API hoặc điền slot + đối soát.

## Bằng chứng đo thật

- Bench API 1M vòng cuối (poll worker 60s mặc định, máy riêng):
  list 26,3 / composite 86,2 / count 18,0 / aggregate 82,9 /
  trigram 13,7 / deep keyset 56,6 / reference 4,4 ms p95 xấu
  nhất; row-predicate BLOCKED như cũ. totalCount đối chứng:
  branch HN 180.000, composite 60.000, reference rỗng 0;
  aggregate 5 nhóm × 180.000.
- EXPLAIN ANALYZE SQL: page list 0,24ms, composite 0,47ms,
  reference 0,06ms, count 35,7ms, count composite 112,9ms,
  aggregate 127,5ms, children 0,06ms; mismatch/dirty/INVALID 0.
  Số SQL count/aggregate trước bản parallel+custom-plan; API
  vòng cuối thấp hơn nhờ hai cơ chế đó.
- Độ nhạy vacuum: sau vòng ghi nặng E1 (39k PUT + backfill) chưa
  vacuum, aggregate API 310,9ms (3,6× vật lý); sau VACUUM
  ANALYZE 168,0ms; bản cuối parallel+custom-plan 82,9ms. Pilot
  phải theo dõi autovacuum/visibility map, không chỉ p95 ấm.
- E1 probe `qa/gd1/e1_probe.py`: A/B/C PASS (A chạy hai lần:
  39.006 và 27.440 PUT thành công, lệch slot 0 cả hai).
- http_probe `--expect-ready` 26/26 PASS; legacy
  `/api/data-objects/definitions` + `/audit` 200.
- Module test + arch-gate PASS; PromotionRegistryDdlTest phủ DDL
  hai chiều NULLS LAST, auto-promotion tràn slot, unique partial,
  deadlock transient.

## Quyết định ngữ nghĩa — khuyến nghị spike, chờ Toàn chốt

Hiện corpus/Java/TS đã giả định các khuyến nghị này; chưa tuyên
bố đóng băng đặc tả, chưa migration biểu thức cũ trước khi chốt.

| # | Quyết định | Khuyến nghị (spike/spec hiện hành) | Trạng thái |
|---|---|---|---|
| 1 | Null lan truyền | Số học/hàm với null → null, Kleene ba trị, thay null→0 | Chờ chốt |
| 2 | Round | `round(-2.5) = -3`, HALF_UP xa 0 | Chờ chốt |
| 3 | Bằng nhau khác kiểu | `'1' == 1` false, kiểu chặt không ép ngầm | Chờ chốt |
| 4 | So sánh chuỗi số | `'10' > '2'` false (chuỗi), thứ tự code point NFC trong biểu thức | Chờ chốt |
| 5 | Sắp xếp danh sách tiếng Việt | Một thứ tự duy nhất người dùng thấy đối chiếu SQL sort: khuyến nghị collation tiếng Việt ở tầng danh sách, biểu thức giữ code point | Chờ chốt + probe P2.5 |

12 ambiguity (`qa/gd1/ambiguity_probes.json`), khuyến nghị theo
kết quả spike đo thật, ca spike ghi "cần đo" là đề xuất riêng:

| Ca | Khuyến nghị | Căn cứ |
|---|---|---|
| amb-001/002 thứ tự khác kiểu | Lỗi kiểu | Spike error |
| amb-003/004 bằng nhau khác kiểu có bool | false, không lỗi (nhất quán `'1'==1`) | Đề xuất riêng, spike error/cần đo |
| amb-005/006 null với toán hạng sai kiểu | Null thắng, trả null | Spike null |
| amb-007/008 short-circuit bỏ kiểm kiểu nhánh chết | `true\|\|1 = true`, `false&&2.5 = false`; type-checker vẫn bắt lỗi tĩnh | Spike |
| amb-009 coalesce nuốt lỗi phía trước | Không nuốt lỗi, chỉ bỏ null (che lỗi dữ liệu là nguy hiểm) | Đề xuất riêng ngược spike `'x'` |
| amb-010 biến lạ trong coalesce | Lỗi unknown-field | Đề xuất riêng, spike cần đo |
| amb-011 điều kiện `?:` không bool/null | Lỗi kiểu, không truthy | Đề xuất riêng, spike cần đo |
| amb-012 hàm sai kiểu đối số | `EXPRESSION_TYPE_ERROR` | Spike dự đoán error |

Chốt xong phải vào corpus/spec cùng diff và chạy lại fuzz
TS↔Java trước đóng băng E2.

## File đã sửa

- `modules/platform/recordstore/.../PromotionRegistry.java`:
  auto-promotion, sort index hai chiều, expression v3, unique
  partial `_uq2`, single-flight, transient retry, dọn INVALID.
- `modules/platform/recordstore/.../FieldTypes.java`:
  `isAutoPromotedCandidate`.
- `modules/platform/recordstore/.../JdbcRecordStore.java`: duy
  trì slot auto khi ghi, parallel + custom plan count/aggregate.
- `app/.../V34__record_index_shape.sql`: bỏ slot index nền V29,
  children index thêm id.
- Test `PromotionRegistryDdlTest`; QA `bench_setup.py`,
  `e1_probe.py`, `make_diff_requests.py`, `explain_check.py`,
  `seed_1m.sql` cập nhật slot/oracle.

## Push

Quét credential toàn cây: không credential thật, không
.pem/.key/.env thật (chỉ `infra/.env.example` placeholder), 4 hit
fixture test có sẵn từ main như cổng trước. Branch
`core-generic-gd1` chuẩn bị local, chưa push — push cần Toàn
duyệt như thường trực.
