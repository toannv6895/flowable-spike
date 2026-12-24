# GĐ1 core generic — báo cáo cổng integrator+QA (E1–E6 + design §8)

Ngày 2026-12-23 (đêm ICT). Cây `~/workspace/flowable-core-generic`
(không phải git repo; nền main `b6b6c9f` theo checklist S0).
Nguồn lát: `gd1-devB.md`, `gd1-devC.md`, `gd1-devD.md`,
`gd1-devE.md`, `gd1-qaF.md` + `qa/gd1/`. **Không có
`gd1-devA.md`** — lát A chỉ có code/test expression trong cây
(24 file main, CorpusTest + FuzzDifferentialTest 12.000 ca oracle
Java + ExpressionEngineTest); cổng này tự kiểm chứng thay báo cáo.
EC2 `i-0ac01cee4ec1f310f` (m6i.2xlarge 8 vCPU/32 GiB,
ap-southeast-1) dùng chung nhiều đội: mọi heavy job chờ
load1 < 7 hai lần liên tiếp (tối đa 30 phút/lượt) rồi mới chạy,
Maven `-T 4`, ghi load kèm số đo. PostgreSQL 17 docker riêng
`gd1gate-pg` (shared_buffers 1GB, work_mem 64MB), profile
`dev,postgres` (dev-header chỉ để probe; postgres đơn độc vẫn
fail-closed dev-header như thiết kế P0). Container test đã xoá
sau cổng; EC2 giữ running (máy dùng chung).

## Verdict tổng: PARTIAL — chưa đóng GĐ1, chưa sẵn sàng GĐ2

Một bất biến đỏ = chưa đóng (checklist). Đỏ chính: E6 benchmark
1M (list/composite/reference p95 vượt ngưỡng, aggregate seqscan
2,2× vật lý), differential API cũ 565 endpoint chưa chạy hai
phía, quyết định ngữ nghĩa/ambiguity chờ Toàn, P5.1 dữ liệu bẩn
thật BLOCKED. Không ghi sẵn sàng GĐ2 theo chỉ đạo thường trực
vì cổng chưa PASS toàn bộ.

| Cổng | Verdict | Bằng chứng chính |
|---|---|---|
| E1 promotion | PARTIAL | Registry 7 hàng qa-bench ready trên 1M (promoted code/amount/total, expression branch/status/customer, trigram name), slot↔JSONB mismatch 0, dirty 0, INVALID index 0; chưa đo 50 loại/backfill đua ghi/INVALID recovery |
| E2 biểu thức/fuzz | PARTIAL | Fuzz TS↔Java↔oracle 10.000/10.000 lệch 0, corpus 561/561 hai phía; 4 quyết định ngữ nghĩa + 12 ambiguity chờ Toàn đóng băng spec |
| E3 API song song | PARTIAL | Legacy HTTP smoke PG + adapter drill PASS; differential 565 endpoint hai phía chưa chạy, telemetry/tiêu chí tắt API cũ chưa chốt |
| E4 sàn phân quyền | PARTIAL | http_probe E4 PASS hết (tenant khác 404 không rò, không nhóm 404/403, principal rỗng 403, unique oracle không lộ, aggregate tenant khác rỗng); row-predicate P4.4 BLOCKED |
| E5 migration | PARTIAL | Drill cắt chuyển/rollback PASS 8/8 mất mát 0 sau sửa allocator; P5.1 số bẩn thật BLOCKED chờ bản sao dữ liệu, quyết định `__legacy_open__`/principal hệ thống mở |
| E6 hiệu năng | PARTIAL | Pilot 100k mọi shape PASS; benchmark 1M FAIL list 511ms/composite 475ms/reference 1.987ms (ngưỡng 300), aggregate 876ms seqscan; máy 8 vCPU dùng chung, chưa đo pilot 4 vCPU riêng |
| §8 còn lại | PARTIAL | Boot H2/PG trống/V28→V30, race/unique/clientId/computed/history PASS; differential đầy đủ + một số probe sâu chưa chạy |

## Việc integrator đã làm trên cây

1. **Flyway V30** `V33__dataobject_cutover.sql` đúng DDL lát E đề
   xuất (đối chiếu entity: `do_cutover_flag`,
   `do_legacy_instance_meta`, `do_legacy_id_counter` seed từ
   `max(do_instance.id)+1`, 2 chỉ mục tra ngược
   `record_migration_map`).
2. **Index**: `check-index --write` (218 → 223 cạnh Maven, thêm
   dataobject→recordmodel/recordstore, recordmodel→kernel,
   recordstore→expression/kernel) rồi `--check` PASS.
3. **Baseline ratchet** cập nhật theo actual đo thật EC2
   arch-gate (không buffer): cross 819→890, edges 185→188,
   kernelImports 102→106, apiSurfaceRecordmodel 7/8→11/33,
   frameworkApiRecordmodel 0→4 (Jackson annotation trên record
   api), cạnh mới/grown ghi trong header baseline (gồm addendum
   recordstore→recordmodel 19→20 do fix computed).
   `domainFrameworkImports` giữ 8 bằng cách dời
   `LegacyDirtyDataAnalyzer` domain→application + sửa import test.
4. **Pom regenerate**: `generate-poms.py --place` rồi `--check`
   diff rỗng, baselineEdges 188 khớp scan. Thêm
   `jackson-databind` runtime vào APP_RUNTIME trong
   `generate-poms.py`: jar đóng gói trước đó chết
   `ClassNotFoundException: ObjectMapper` vì Flyway 11 cần
   Jackson 2 mà Boot 4 chỉ có Jackson 3 (lỗi có sẵn từ main,
   cổng §8 bắt được); exemption app đổi test→runtime.
5. **Exemption** `declared-not-imported.tsv`: 4 hàng
   spring-boot-starter-test (dataobject/expression/recordmodel/
   recordstore) + 2 hàng spring-core compile
   (recordmodel/recordstore).
6. **Fix bean lát C**: `RecordDefinitionServiceImpl` 2 constructor
   không `@Autowired` → app chết `No default constructor found`
   cả H2 lẫn PG. Thêm `@Autowired` constructor public 4-arg.
7. **Fix computed tập con rỗng** (lỗi thật §8.1): cha chưa có
   dòng con → `sum(lines.amount)` lỗi "Tập con không tồn tại".
   `ComputedFields.evaluate` bổ sung CHILD_COLLECTION đã khai
   với `List.of()` nếu vắng (sum=0, avg=null).
8. **Fix registry đường đọc** (lỗi thật E1/E6): publish không
   gọi được recordstore (chiều phụ thuộc ngược) nên loại publish
   + seed thẳng không có chỉ mục nền. `JdbcRecordStore.runQuery`
   + `aggregate` gọi `registry.ensureRegistry` trước khi lấy slot.
9. **Fix LegacyIdAllocator** (lỗi thật E5, drill bắt được, mất
   dữ liệu): bộ đếm V30 gieo một lần, bảng cũ còn nhận ghi trước
   cắt chuyển → cấp trùng id cũ, rollback ghi đè/mất bản ghi.
   Mỗi lần cấp nâng đếm trên `max(do_instance.id)` và
   `max(record_migration_map.old_id)`.
10. **Sửa test/oracle/probe QA**: `MigrationLifecycleTest` stub
    varargs; `fuzz_gen.py` sinh `round(x, 0)` đúng spec v2 (lệch
    508/10.000 ca lớp này trước sửa, 0 ca khác); `http_probe.py`
    theo validator thật (sensitive/projectable/typeRef/orderBy);
    seed bench slot đúng registry đo thật (code→prom_text_1,
    amount→prom_num_1, total→prom_num_2; branch/status/customer
    chỉ mục biểu thức) + `explain_check.py` tương ứng;
    `CutoverDrill` verify trước ghi sau cắt chuyển (verify sau
    ghi lệch checksum là đúng thiết kế).
11. **Runner mới** `qa/gd1/`: `ts_fuzz_runner.mjs`,
    `JavaFuzzRunner.java`, `CutoverDrill.java`.
12. **Quét credential** toàn cây lần cuối (2.260 file/29MB trừ
    node_modules/target): không credential thật, không
    .pem/.key/.env; 4 hit fixture test có sẵn từ main.

## Bằng chứng đo thật (UTC 2026-12-23)

- **Fuzz TS↔Java↔oracle 10.000/10.000 lệch 0 PASS** (E2):
  hạt giống 20261223, `fuzz_compare.py` mismatches 0. Corpus
  561 ca TS 561/561 + Java CorpusTest SUCCESS.
- **Module test EC2**: expression/recordmodel/recordstore/
  datadictionary/dataobject BUILD SUCCESS (vòng cuối
  dataobject+recordstore sau fix allocator SUCCESS).
- **arch-gate PASS** vòng cuối (ratchet 3/3, DependencyGraph
  6/6, check-index 223 cạnh) sau baseline addendum mục 3.
- **Boot**: H2 lên, definitions/instance 503 đúng §8; PG trống
  Flyway V1–V30 thành công; V28→V30 dữ liệu OLD-1 còn,
  counter next=2; legacy definitions 200.
- **http_probe PG thật 26/26 PASS** (17:57Z): publish 3 loại,
  computed sum=0.3 bỏ qua client total, hai PUT cùng rowVersion
  1 qua 1×409, business_key 50 luồng đúng 1 thành công,
  clientId replay/409, E4 toàn bộ, query/sort allowlist,
  sửa status bị từ chối, xoá đích reference bị block, history.
- **Registry 1M**: publish + query kích hoạt, 7 hàng pending→
  ready trong ~20s (poll 1s), code unique index tạo thành công,
  slot mismatch code/amount = 0, dirty = 0, INVALID = 0.
- **Bench pilot 100k** (load1 ~5, 3 vòng×50, worst p95):
  list 58,3ms, composite 31,5ms, count 27,5ms, aggregate
  88,8ms, trigram 31,7/21,3ms, deep keyset 21,7ms,
  reference 2,2ms — mọi shape PASS ngưỡng.
- **Bench benchmark 1M** (load1 7,5–10,3 máy dùng chung):
  list **511ms FAIL**, composite **475ms FAIL**, count 70ms,
  aggregate 876ms (ngưỡng script 1s PASS nhưng seqscan),
  trigram 37,8/20,0ms, deep keyset 127ms,
  reference **1.987ms FAIL** (vòng 2–3: 2,0/2,3ms — plan lật),
  row-predicate BLOCKED.
- **EXPLAIN 1M**: list/count/business_key không seqscan PASS;
  aggregate_promoted + children_of_parent seqscan FAIL.
  Chẩn đoán SQL đúng dạng API: count branch 81ms (index scan
  180k hàng), page sort amount DESC NULLS LAST 113ms (sort
  trên 180k hàng branch — planner không dùng slot index ngược
  vì NULLS LAST + filter biểu thức), composite count 114ms +
  page 175ms, reference filter customer='' 1.794ms (planner
  chọn pkey theo ORDER BY id, bỏ chỉ mục biểu thức customer).
  Aggregate JSONB 528ms vs bảng vật lý tương đương 239ms
  = 2,2× (ngưỡng ≤2×).
- **Drill cắt chuyển/rollback PASS 8/8** (18:23Z): legacy
  create 2, dryRun sạch, apply checksumMatch, adapter read giữ
  id+data, verify dual-read checksumMatch, ghi sau cắt chuyển
  qua API cũ, rollback LEGACY checksumMatch, mất mát 0 (3 bản
  ghi gồm sau cắt chuyển). Trước fix allocator drill FAIL mất
  1 bản ghi + ghi đè id — bằng chứng lỗi thật đã sửa.
- **Legacy HTTP smoke PG**: definitions 200, instances list
  đủ 3 bản ghi sau rollback, records definitions/query 200.
- **Probe tĩnh QA F**: `arch_gate_qa.sh --static` PASS;
  corpus_check PASS_WITH_GAPS; differential qf85ii static
  21 model/3 biểu thức plain; consumer inventory tĩnh xong.

## Carry-over / quyết định chờ Toàn

1. E6: sửa plan list/reference/aggregate ở 1M (count+page hai
   truy vấn quét 180k hàng; sort NULLS LAST; reference filter
   + sort id; groupBy JSONB) — cần thiết kế chỉ mục tổng hợp/
   promotion thêm hoặc đổi ngữ nghĩa sort, không sửa vội ở cổng.
   Đo lại trên máy riêng 4 vCPU pilot.
2. Differential API cũ 565 endpoint hai phía + telemetry/
   tiêu chí tắt API cũ (E3).
3. Ngữ nghĩa biểu thức: null lan truyền, round HALF_UP xa 0,
   `'1'==1` false, `'10'>'2'` false + collation Việt; 12
   ambiguity probes (E2).
4. `__legacy_open__`, principal vắng mặt qua actor hệ thống,
   khoá update/fence API mới/trường tên hệ thống (E3/E5).
5. P5.1 số bẩn thật trên bản sao dữ liệu; E1 50 loại/backfill
   đua ghi/INVALID recovery; row-predicate P4.4.

## Push

Chưa push. Cây sẵn sàng chuẩn bị branch `core-generic-gd1`
(không main) khi Toàn duyệt: 2.260 file/29MB, quét credential
sạch. Vì verdict PARTIAL, khuyến nghị sửa E6 + chốt quyết định
mục trên rồi chạy lại cổng rút gọn trước khi đóng GĐ1/GĐ2.
