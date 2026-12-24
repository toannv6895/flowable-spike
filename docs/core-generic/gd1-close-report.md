# GĐ1 core generic — đóng blocked promotion50/predicate/http_probe trên PostgreSQL thật

Ngày 2026-12-24. Nền main `4686e1b` (GĐ1 + GĐ2 lát 1), branch
`core-gd1-close-20261224`. Máy đo EC2 m6i.2xlarge 8 vCPU/30 GiB
ap-southeast-1, PostgreSQL 17 docker riêng từng pha
(`shared_buffers=1GB, work_mem=64MB`, khớp gate2), app cổng
18091–18094, DB/container riêng; không đụng stack UI Gate
8080/5173. Ngưỡng đăng ký trước khi chạy:
`gd1-promotion50-thresholds.md` (commit `bbba526`, 07:30 ICT,
trước mọi lần đo). Không push main; integrator hợp nhất.

## Verdict

- **Promotion50 + predicate hình dạng + http_probe: PASS** theo
  ngưỡng đăng ký trước, sau 3 vòng sửa gốc (dưới). Trước sửa:
  FAIL rõ (registry không về ready, write 3,88× baseline).
- **Ca đối kháng bổ sung: PASS** — ghi đồng thời lúc backfill,
  tenant thứ hai nóng, kill worker giữa CREATE INDEX,
  demote/đổi tên, transition GĐ2 lát 1 qua HTTP/PG thật.
- **GĐ1 tổng vẫn PARTIAL tường minh**: D1 ngữ nghĩa biểu thức,
  D2 telemetry/tiêu chí tắt API cũ, D3 row-predicate ép thật
  (predicate ở đây chỉ đo hình dạng, không phải phân quyền hàng),
  D4 tương thích cũ — chưa chốt (`gd1-decision-pending.md`).
  PASS đo đạc không tự đóng D1–D4 và không tự mở pilot nhiều loại.

## Số đo cuối (sau sửa, DB tươi, cùng máy)

Baseline 1 loại nóng 200k dòng: registry 20,8s, write p95
11,37 ms, list 34,5 ms, count 28,3 ms, aggregate 40,3 ms.

Promotion50 (50 loại, 298k dòng, loại nóng 200k):

| Chỉ số | Ngưỡng | Đo |
|---|---|---|
| Slot mismatch / INVALID / pending / failed / thiếu chỉ mục sắp xếp | 0 | 0 / 0 / 0 / 0 / 0 |
| Registry ready (400 hàng) | báo cáo | 87,0 s (+ ensure chỉ mục sắp xếp 30,2 s) |
| Chỉ mục `record_instance` | báo cáo | 756 chỉ mục, 490 MB; toàn bảng 650 MB |
| List p95 loại nóng | < 300 ms | 131,6 ms (vòng trước 48,6–51,7 ms; biến thiên checkpoint) |
| Channel tràn slot p95 | < 300 ms | 50,5 ms |
| Count p95 | < 300 ms | 25,9 ms (total 40.000) |
| Predicate mẫu p95 | < 300 ms, total khớp SQL, leak 0 | 43,0 ms, 13.333 = SQL, leak 0 |
| Aggregate p95 | < 1 s và ≤ 2× vật lý | 38,7 ms; vật lý EXPLAIN 29,2 ms; tỉ lệ 1,33× |
| Write p95 | ≤ 3× baseline | 20,0 ms; tỉ lệ 1,76× |
| Loại 51 vượt trần NUM=4 | lỗi rõ ≥ 400 | 400 ngay lúc publish, nêu trần 4 |

http_probe `--expect-ready` rerun head hiện tại: **26/26 PASS**
trên cả DB promotion50 lẫn DB đối kháng.

## Ba vòng FAIL → sửa gốc

1. **Registry không về ready** (trước sửa: 49/400 ready sau
   ~9,5 phút, 88 chỉ mục, bảng 4,1 GB/298k dòng; tốc độ ~1,5
   hàng/phút). Gốc: backfill từng slot (mỗi slot một lượt UPDATE
   cùng dòng) xen kẽ tạo chỉ mục, mỗi lượt cập nhật chạm mọi chỉ
   mục đã tạo trên bảng chung; worker một luồng. Sửa
   (`8efb035`): backfill mọi slot pending của một loại trong cùng
   lượt UPDATE theo lô, vị từ `IS DISTINCT FROM`; hoãn tạo chỉ
   mục tới khi hết backfill promoted; xây chỉ mục song song
   (maintenance workers). Cùng commit sửa hai lỗi tiềm ẩn đo
   được bằng phân tích + ca đối kháng: `ensureReadyIndexes`
   LIMIT 200 theo `created_at` làm hàng ready thứ 201+ đói vĩnh
   viễn ở 50 loại (350 hàng promoted+expression) → xoay vòng
   offset; demote/đổi tên không thu hồi slot (slot chết chặn
   trường mới) → hàng stale đánh `dropped`, slot giải phóng,
   worker dọn chỉ mục vật lý, hàng dropped được hồi sinh khi
   trường khai lại.
2. **Write 3,88× baseline, chỉ mục 17 GB** (756 chỉ mục không
   partial, registry 354,8 s, ensure 151,2 s, write 18,92 ms so
   baseline 4,88 ms). Sửa (`def54c5`): chỉ mục registry partial
   theo (tenant, loại) — sort `_asc2/_desc2`, expression `_v4`,
   trigram `_p`, bản cũ bị drop khi nâng cấp; `force_custom_plan`
   tách khỏi `parallel-workers`. Kết quả: chỉ mục 490 MB, toàn
   bảng 650 MB, registry 87 s, ensure 30 s.
3. **Transition happy 503** trên PG thật: GĐ2 lát 1 thêm op
   `TRANSITIONED` nhưng thiếu migration mở rộng check constraint
   change log V32 → mọi transition vỡ 23514 và rollback. Sửa
   (`31c7b80`): migration V35 mở rộng constraint. Hợp nhất
   2026-12-24: chỉ giữ một V35 duy nhất
   `V35__record_change_log_transitioned.sql` của đội B (siêu tập:
   cùng nới constraint `drop ... if exists` + cột
   execution_id/status_from/status_to + chỉ mục execution); bản
   `V35__record_transition_changelog.sql` của đội A bị loại để
   tránh trùng phiên bản Flyway. Execution là V36. Kèm sửa đường ghi `force_custom_plan`
   mọi giao dịch recordstore (`4522fe5`): generic plan không
   chọn được partial index khi kiểm unique.

Trung thực về write tuyệt đối: write p95 baseline tăng từ
3,76–4,88 ms (không partial) lên 11,37–17,46 ms (partial, sau
custom-plan đường ghi là 11,37 ms) trong khi write 50 loại giữ
~17–20 ms; tỉ lệ đạt ngưỡng ở cả ba vòng partial
(1,32×/1,07×/1,76×) nhưng một phần do baseline xấu đi, chưa
phải write 50 loại nhanh lên. Profiling đường ghi (kiểm unique,
planning, WAL/checkpoint) là carry-over trước pilot; không tuyên
bố trần write đã tối ưu.

## Ca đối kháng (DB riêng, `qa/gd1/gd1_adversarial.py`)

- Ghi đồng thời lúc backfill: seed 200k slot NULL, 8 luồng ×
  25 create + 40 update trong lúc pending — đều qua, ready không
  failed, mismatch 0, total HN 40.160 đúng kỳ vọng.
- Tenant thứ hai nóng cùng typeKey 200k dòng: ready, mismatch 0,
  list p95 112,7 ms (< 300), total HN 100.000, tenant 1 giữ
  40.160 không rò.
- Kill worker giữa CREATE INDEX: giết cứng app khi
  `pg_stat_progress_create_index` đang building (pending 2),
  khởi động lại — registry ready 8/8, INVALID cuối 0 (đo sau khi
  ensure xong; chỉ mục đang xây dở có `indisvalid=false` nên
  script chờ hết building mới đo), mismatch 0, total đúng.
  INVALID ngay sau kill đo được 0: backend PostgreSQL không để
  lại chỉ mục hỏng trong ca này; đường tự dọn INVALID của worker
  vẫn là cơ chế dự phòng đã có từ gate2, chưa được kích hoạt
  trong ca đo này — ghi rõ, không tuyên bố đã chứng minh nhánh đó.
- Demote: 4 aggregatable đầy NUM, demote m3 rồi thêm m4 —
  m3 `dropped`, m4 nhận đúng slot `prom_num_4`, ghi/aggregate
  chạy, mismatch 0. Đổi tên khi đã có instance: publish từ chối
  409 breaking rõ, định nghĩa cũ truy vấn đúng, mismatch 0.
- Transition: happy APPROVED, sai trạng thái nguồn chặn,
  rowVersion cũ chặn, guard `total > 0` chặn giữ DRAFT, cạnh
  không khai chặn, tenant chéo 404, race duyệt đôi đúng một
  thắng, history có TRANSITIONED.

## Test

- Regression mới trong `PromotionRegistryDdlTest`: demote/rename
  giải phóng slot, stale detection, ensure offset xoay vòng,
  backfill SQL một lượt + distinct, DDL partial — 11/11 PASS.
- Targeted recordmodel + recordstore + dataobject (kèm module
  phụ thuộc trong reactor): BUILD SUCCESS, 0 failure.
- Arch-gate: ratchet + dependency graph BUILD SUCCESS;
  check-index PASS khi chạy qua `python3` (file thiếu quyền
  thực thi trong git nên script arch-gate báo BLOCKED ở bước đó —
  lỗi mode có sẵn trên main, không thuộc diff này).
- Script đo: `qa/gd1/gate3_promotion50.py` (ngưỡng cứng trong
  verdict, baseline qua `QA_P50_WRITE_BASELINE_MS`, thiếu baseline
  là FAIL), `qa/gd1/gd1_adversarial.py` (main/kill-setup/kill-verify).

## Tồn đọng / quyết định còn mở

- D1–D4 chưa chốt → GĐ1 PARTIAL, row-predicate ép thật chờ D3.
- Ngân sách chỉ mục G6.3: 756 chỉ mục/490 MB cho 50 loại ×
  298k dòng là số đầu vào; trần số loại/tenant cho pilot vẫn là
  quyết định, đo này không tự đóng.
- Write đường ghi profiling (trên), CREATE INDEX partial vẫn
  quét toàn bảng khi xây (750 lượt xây ở 50 loại là phần chính
  của 87 s registry + 30 s ensure).
- DB cũ nâng cấp: chỉ mục không partial bị drop khi ensure chạy
  qua hàng đó (xoay vòng 200/vòng); cửa sổ chuyển đổi vẫn đúng
  kết quả truy vấn, chỉ tốn đĩa tới khi dọn xong.
