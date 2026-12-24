# QA F — kịch bản probe P1–P6 chưa tự động hoá hết bằng script

Mỗi kịch bản: điều kiện vào, bước, oracle, tiêu chí đóng. Script tự động
tương ứng ghi ở đầu mục. Một bất biến đỏ = chưa đóng GĐ1 (checklist).
Số đo ghi cấu hình máy/DB/build, hạt giống cố định, 3 vòng lấy xấu nhất.

## E1 Promotion (P1.1–P1.6) — script: explain_check.py (đối soát/INVALID)

- **P1.1 quy mô loại:** publish 50 loại × 5 trường indexed, 10 loại nóng
  promote 3 trường/loại trên cùng `record_instance`, seed 100k/loại nóng.
  Đo: số slot đã cấp/loại + toàn bảng, kích thước hàng trung bình loại
  không promote trước/sau, p95 ghi loại không liên quan, thời gian cấp
  slot mới khi 10 client đang ghi. Oracle: loại không liên quan p95 ghi
  không chậm rõ (>20% so với trước promote, cùng máy/vòng); vượt trần
  slot text4/num4/ts2/bool2 bị chặn publish nêu trường. Chậm rõ →
  điều kiện thu hẹp D2 (bảng vật lý loại nóng) trước GĐ2.
- **P1.2 lệch hai nguồn:** promote `amount`; ghi qua API mới, API cũ
  (adapter E), import, sửa JSONB tay giả lập legacy. Sau mỗi đường chạy
  đối soát `explain_check.py` (slot↔JSONB lệch = 0) hoặc đường đó bị
  chặn tường minh có lỗi rõ. Lệch > 0 = lỗi cổng, không carry-over.
- **P1.3 backfill đua ghi:** loại 500k dòng chưa promote → publish bản
  promote; 10 client cập nhật chính trường đang promote trong lúc
  backfill lô 5.000. Oracle cuối: slot = JSONB 100% dòng, không mất
  cập nhật (đếm version), ghi thường không lỗi, chờ khoá p95 ghi trong
  ngân sách E6; backfill resumable sau giết job giữa chừng.
- **P1.4 bẩn + unique:** gieo `dirty_corpus.py` qua đường legacy, tạo
  unique trên trường safe-cast còn quarantine. Oracle: dirty_count đúng
  manifest, publish báo chưa hoàn tất, unique vi phạm bị phát hiện —
  "tạo chỉ mục thành công" im lặng = FAIL.
- **P1.5 đổi định nghĩa trường nóng:** đổi kiểu/đổi tên/xoá trường đã
  promote+indexed trên 100k dòng. Ghi thời gian, khoá, trạng thái
  publish, đường lùi; slot thu hồi chỉ sau backfill-null xong.
- **P1.6 chỉ mục hỏng:** giết tiến trình giữa `CREATE INDEX
  CONCURRENTLY`. Oracle: registry hiện failed/pending đúng, truy vấn
  không dùng INVALID index (`explain_check.py` invalid = 0 sau hồi
  phục), tạo lại được không cần DBA tay.

## E2 Biểu thức (P2.1–P2.6) — script: corpus_*, fuzz_*, js_corpus_runner

- **P2.1 gương Java:** corpus hợp đồng qua runner Java của lát A
  (CorpusTest) 100% gồm error code; lệch phân loại lỗi cài đặt / mơ hồ
  đặc tả / khác nền tảng. Trước đó không đóng băng cú pháp.
- **P2.2 fuzz:** `fuzz_gen.py --count 10000` → runner Java + runner TS
  v2 → `fuzz_compare.py` lệch 0 (cả mã lỗi + vị trí khi hai phía xuất).
  Ca lệch tối thiểu hoá vào corpus vĩnh viễn qua integrator.
- **P2.3 đường thật:** cùng corpus qua HTTP + JSON + JSONB + đọc lại +
  tính lại server (http_probe computed + ca decimal chuỗi/number cũ,
  scale `1.00`/`1e2`, >2^53). Number mất chính xác bị phát hiện/cảnh
  báo, không tính tiếp im lặng.
- **P2.4 SQL pushdown:** GĐ1 tuyên bố không dịch biểu thức tổng quát
  (expression-spec); kiểm bằng grep danh sách trắng trong QueryCompiler
  + `arch_gate_qa.sh`. Toán tử dịch thêm phải có corpus con trên PG thật.
- **P2.5 ngữ cảnh/sắp xếp:** corpus context/timezone/collation hai phía;
  thứ tự sắp xếp danh sách (SQL) đối chiếu so sánh biểu thức — một thứ
  tự duy nhất người dùng thấy, chốt trước đóng băng.
- **P2.6 biểu thức thật:** `differential_qf85ii.py static` trích biểu
  thức qf85ii (3 computed `quantity * unitPrice` ở fixture hiện tại);
  mở rộng trích toàn bộ form/page trong DB mẫu khi có stack: báo tỉ lệ
  parse/type-check/đổi kết quả v1→v2, hạn chót hết legacy không-kiểu.
- **Ambiguity:** `ambiguity_probes.json` 12 ca chờ chốt; chưa chốt =
  chưa đóng băng đặc tả, fuzz cổng không chứa vùng này.

## E3 API song song (P3.1–P3.4) — script: consumer_inventory, differential

- **P3.1 kiểm kê:** `consumer_inventory.py` (tĩnh) + telemetry
  LegacyApiTelemetry đếm gọi theo endpoint/consumer từ GĐ1; phân loại
  nội bộ/template/script. Không danh sách + số gọi = không tuyên bố tắt.
- **P3.2 phân kỳ:** bảng phân kỳ có chủ đích ở `gd1-qaF.md` §5 là tài
  liệu sản phẩm; differential http phát cùng request hai phía, phân kỳ
  ngoài bảng = lỗi cổng.
- **P3.3 ghi chéo:** ghi API mới → đọc API cũ và ngược lại, sửa đồng
  thời hai phía, xoá mềm vs cứng, unique va chạm. Oracle: nhất quán
  theo ma trận sở hữu ghi (tenant, loại), hoặc phía không sở hữu bị
  chặn ghi tường minh — không "ghi được nhưng phía kia không thấy".
- **P3.4 cắt chuyển + lùi:** xem rollback drill dưới đây.

## E4 Sàn phân quyền (P4.1–P4.4) — script: http_probe --only tenant

- **P4.1 ma trận rò:** actor {admin tenant, có nhóm, không nhóm, tenant
  khác, không danh tính} × {đọc, danh sách, count, lọc/sắp xếp từng
  trường, aggregate dòng con, reference một cấp, contains, tạo trùng
  unique, đọc định nghĩa}. Oracle: không ô nào phân biệt được dữ liệu
  ngoài quyền qua số lượng/thứ tự/mã lỗi/thông điệp; 404 thống nhất.
- **P4.2 oracle nhị phân:** actor không quyền loại đích lọc
  `customer.creditLimit > X` + count lặp lại thu hẹp khoảng; suy được
  giá trị trong ≤40 lần gọi = rò, bất kể trường có hiện trong response.
- **P4.3 identity rỗng:** không header, X-User rỗng, dev-header giả lập,
  cả đường adapter API cũ → 403 fail-closed, không thành hệ thống
  (CurrentUserContext unset = bypass là lỗ P0, core mới không xây trên).
- **P4.4 predicate GĐ5:** bench_list hình dạng `list_with_row_predicate`
  (nhóm branch-hn) đo p95 + plan trong cổng E6.

## E5 Migration (P5.1–P5.5) — script: dirty_corpus, checksum, differential

- **P5.1 đếm bẩn:** chạy khô trên bản sao toàn bộ định nghĩa/instance
  hiện có (gồm qf85ii): sai kiểu, thiếu bắt buộc, trùng business_key,
  reference hỏng, số dạng chuỗi, ngày sai, enum lạ, trường lạ — số
  lượng + ví dụ. Đầu vào chốt lại ước tính migration.
- **P5.2 corpus bẩn:** `dirty_corpus.py --check` đối chiếu manifest
  21 dòng/17 bẩn/9 lớp; báo đúng từng bản ghi, không dừng lỗi đầu.
- **P5.3 bảng phân loại thay đổi:** ma trận thay đổi × có dữ liệu ×
  kết quả (cho phép/chặn/cần chuyển đổi) duyệt trước code recordmodel;
  mỗi ô một test; ngoài bảng chặn publish mặc định.
- **P5.4 lịch sử không đổi:** instance version cũ mở lại sau publish
  version mới (đổi computed, thêm/xoá trường): giá trị lịch sử đúng
  ngữ nghĩa đã chốt, oracle tính tay; lọc/unique xuyên version rõ.
- **P5.5 cắt chuyển + lùi thật:** rollback drill dưới đây, gồm ghi sau
  cắt chuyển rồi lùi; mất mát = 0 hoặc tuyên bố cửa sổ mất mát.

## Rollback drill (P3.4/P5.5, G3.1/G5.3)

1. Chọn tenant mẫu + loại qf85ii (vd purchaseOrder). Đếm + checksum
   gốc bằng `checksum.py` trên export API cũ; ghi số dòng, checksum tập.
2. Chạy khô chuyển đổi: báo cáo khớp đếm, dirty theo lớp, mọi giá trị
   biến đổi có dòng báo cáo (thiếu = lỗi cổng).
3. Cắt chuyển trong cửa sổ bảo trì đo thời gian: bật cờ (tenant, loại)
   sang recordstore; ghi trong lúc cắt chuyển đi đâu phải rõ (chặn ghi
   có lỗi rõ hoặc hàng đợi), không mất im lặng.
4. Dual-read một chu kỳ: đọc API cũ và mới cùng bản ghi khớp checksum
   chuẩn hoá; ghi mới qua phía sở hữu, phía kia đọc thấy hoặc bị chặn.
5. Ghi thêm/sửa/xoá mềm sau cắt chuyển, rồi lùi cờ về bảng cũ.
   Oracle: dữ liệu sau lùi = gốc + thay đổi sau cắt chuyển đã khai
   (mất mát 0), hoặc tuyên bố tường minh cửa sổ mất mát được chấp nhận
   trước drill. Định nghĩa đã publish version mới và slot/chỉ mục đã
   tạo xử lý ra sao ghi vào biên bản.
6. Lặp drill lần hai sau khi sửa lỗi; hai lần xanh mới đóng cổng.

## E6 Hiệu năng (P6.1–P6.5) — script: seed_1m, bench_list, explain_check

- **P6.1 đầu-cuối:** bench_list 3 vòng xấu nhất, pilot 100k + benchmark
  1M, lạnh + ấm, máy pilot 4 vCPU/16 GiB cạnh benchmark 8 vCPU/32 GiB.
  Ngưỡng checklist E6; aggregate 1M ≤2× tham chiếu vật lý cùng máy.
- **P6.2 hình dạng:** 9 hình dạng trong bench_list (lệch composite, sắp
  xếp không indexed từ chối rõ ở http_probe, reference, trigram có/
  không dấu, trang sâu keyset, count predicate, aggregate tháng×nhóm,
  chi tiết 200 dòng con + computed đo riêng khi có dữ liệu con).
  Mỗi hình dạng ngưỡng riêng hoặc ngoài ngân sách tường minh.
- **P6.3 plan CI:** explain_check.py từng hình dạng; seqscan bảng chung
  hoặc thiếu vị từ partial index = lỗi CI.
- **P6.4 đồng thời + bloat:** bench_list --mixed-load (20 đọc/s + burst
  ghi 10/s) trong lúc backfill/đổi định nghĩa nền; nhiều tenant cùng
  nóng; xoá mềm hàng loạt + vacuum đo kích thước bảng/index.
- **P6.5 ngân sách chỉ mục:** khai indexed/searchable/promotion vượt
  trần bị từ chối nêu con số + chi phí ghi ước tính; đo ghi ở 0/5/10
  chỉ mục biểu thức + GIN + promotion để neo trần.

## Kiến trúc (design §8.8) — script: arch_gate_qa.sh

arch-gate xanh (ratchet + DependencyGraphTest + check-index) trên EC2
một heavy job; không cạnh ngoài DAG ADR-0002; boot H2 records 503 rõ;
boot postgres migrate từ DB trống + DB có dữ liệu V28; quét credential
toàn bộ file set trước mọi push, push cần Toàn duyệt.
