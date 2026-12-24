# ADR-0002: Ba module platform core generic GĐ1 và ngoại lệ tên `recordmodel`

Ngày: 2026-12-23. Người quyết: architect trưởng core generic (thiết kế
`docs/core-generic/gd1-design.md`), phản biện đối kháng cùng ngày
(`gd1-adversarial.md`, 6 cổng vào E1–E6), integrator S0 thi công.
Trạng thái: hiệu lực. Hết hạn/xét lại: khi đóng GĐ1 hoặc khi thêm module
platform tiếp theo vào nhóm "Dữ liệu, nội dung & truy vấn" (nhóm chạm
10 module sau ADR này — trigger C4 architect-rules §7, chỉ mở review,
không tự chuyển gói).

## Bối cảnh

GĐ0 core generic qua cổng giết (JSONB + promotion, biểu thức tự chế AST
một đặc tả + corpus chung, hành động khai báo đạt 3/3). GĐ1 xây nền bản
ghi generic: định nghĩa loại bản ghi có kiểu, lưu trữ JSONB + promotion,
biểu thức có kiểu phía server khớp browser. Cây nền là `main b6b6c9f`
(38 module + app, Flyway tới V28); thiết kế gốc giả định Flyway V26 còn
trống — trên main thật V26–V28 đã dùng (session/secret, SLA), nên
migration record core là **V29**, mọi tham chiếu "V26" trong thiết kế
đọc thành V29.

> Cập nhật hợp nhất 2026-12-24: GĐ1 vào `main` (nền `d802e8f`, Flyway
> main đã tới V31) nên ba migration đánh số lại: record core
> **V32**, dataobject cutover **V33**, record index shape **V34**.
> Báo cáo gate/dev lịch sử trong `docs/core-generic/` giữ số cũ
> V29/V30/V31 của cây GĐ1; code/SQL/tham chiếu tên file dùng số mới.

## Quyết định

1. Thêm ba module platform, nhóm index "Dữ liệu, nội dung & truy vấn"
   (7 → 10 module):
   - `expression` — AST + parser + type-checker + evaluator biểu thức
     có kiểu phía server; đặc tả + corpus chung là hợp đồng.
   - `recordmodel` — định nghĩa loại bản ghi + trường có kiểu, vòng đời
     draft/publish đóng băng, phân loại tương thích.
   - `recordstore` — lưu trữ bản ghi JSONB + promotion slot + chỉ mục
     khai báo, CRUD có version/xoá mềm, truy vấn đẩy xuống DB, change log.
2. DAG một chiều, không cạnh surface→surface hay core-nội bộ mới, không
   sửa allowlist §3:
   `expression` (chỉ kernel khi thật sự import) ← `recordmodel`
   (+ `datadictionary`, `kernel`) ← `recordstore`
   (+ `expression`, `kernel`). Cạnh chỉ vào pom khi có import thật
   (architect-rules §4); DAG ở đây là trần cho phép, không phải khai
   trước. `dataaccess`/`dataaction`/`eventoutbox`/`recordadapter`
   không tạo ở GĐ1 — tạo module rỗng là nợ index không hợp đồng thật.
3. **Ngoại lệ tên có tên:** `recordmodel` ở platform dù hậu tố `model`
   được bảo vệ cho model-type ở surface (architect-rules §6). Lý do giữ
   tên theo kế hoạch core generic §3.1: đây là mô hình định nghĩa loại
   bản ghi, **không phải** model-type của Design (đăng ký model type +
   builder là GĐ6, chiều phụ thuộc khi đó là design → recordmodel).
   Ngoại lệ chỉ đúng một tên này: `tools/arch/new-module` cho phép đúng
   `recordmodel` ở platform, mọi tên `*model` platform khác vẫn bị từ
   chối. Đổi tên (vd `recorddefinition`) phải quyết trước khi lát dev
   đầu tiên merge; sau đó tên đóng băng.
4. Ba module sinh ra đã ở trạng thái api-only (cửa `<module>.api` phẳng
   duy nhất) và vào `API_SURFACE_MODULES` của ratchet ngay từ S0, để
   hợp đồng đóng băng ở S0 không phình lặng lẽ trong các lát dev.
5. Sáu cổng vào đối kháng E1–E6 là điều kiện đóng GĐ1, không phải việc
   "làm nếu còn thời gian": đặc tả promotion đầy đủ (E1), gương Java
   chạy corpus + fuzz trước khi đóng băng API biểu thức (E2), ma trận
   sở hữu ghi API cũ/mới + kiểm kê consumer + tiêu chí tắt API cũ (E3),
   sàn phân quyền tối thiểu fail-closed ngay GĐ1 (E4), migration khô
   trên dữ liệu thật + corpus bẩn (E5), cổng hiệu năng đầu-cuối qua API
   (E6). Chi tiết + probe + điều kiện dừng:
   `docs/core-generic/gd1-checklist.md`.

## Hệ quả

- Tổng module 38 → 41 (+ app = 42 entry root pom); platform 24 → 27.
- Nhóm index "Dữ liệu, nội dung & truy vấn" chạm đúng 10 — module tiếp
  theo vào nhóm này chạm trigger C4, phải mở review gói C trước.
- Ước tính GĐ1 18–26 pw **chưa chốt lại**: chốt sau khi probe rẻ E2
  (gương Java) + E5 (đếm bẩn migration) + E3 (kiểm kê consumer) có số,
  theo phản biện §7. Xây `recordstore` trước ba probe này là đóng băng
  quyết định đắt trước bằng chứng rẻ — thứ tự lát trong checklist ép
  điều đó.
- Ngưỡng tỉ lệ JSONB/vật lý (1,5× trong gd0-editor-scale vs 2× trong
  gd0-storage) chưa chốt một ngưỡng duy nhất (dissent A1); verdict GĐ0
  chưa được trích làm căn cứ mở GĐ1 cho tới khi chốt — ghi trong
  checklist, quyết định của Toàn/architect trước cổng hiệu năng E6.
