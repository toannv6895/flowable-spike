# QA GĐ2 — differential / race / idempotency / tenant oracle

Đội C (QA đối kháng), nền main `4686e1b` (GĐ2 lát 1: máy trạng thái +
transition nguyên tử; executor hành động nhiều bước + bảng execution
chưa có trên main). Phạm vi đóng ở GĐ2: **create / update /
transition / assert(guard)**. `appendMovement` + số dư vật chất hoá
là **carry-over GĐ3 tường minh** — differential ở đây không chứng
minh trừ tồn/trừ phép/thu nợ nguyên tử nhiều bản ghi.

## Chạy

App riêng + PostgreSQL riêng, không dùng cổng 8080/5173 của UI Gate:

```bash
# app: profile dev,postgres, SERVER_PORT=18084, DB_POOL_MAX=50
QA_BASE_URL=http://127.0.0.1:18084 python3 differential_gd2.py
QA_BASE_URL=http://127.0.0.1:18084 QA_POOL_MAX=50 python3 race_gd2.py
```

`QA_POOL_MAX` phải khớp `DB_POOL_MAX` của app; pool được in vào kết
quả race. Race duyệt đôi mặc định 25 vòng (`QA_RACE_ROUNDS`).

## Nội dung

- `differential_gd2.py` — oracle độc lập (Python, hạt giống cố định)
  cho 3 miền GĐ0 (phiếu xuất kho, ngày phép, công nợ) + miền lạ
  (mượn sách): create/update/transition/guard/cạnh sai/phiên bản cũ/
  sửa `status` qua CRUD/chéo tenant, 60 thao tác/miền, đối soát cuối
  trạng thái + rowVersion với oracle.
- `race_gd2.py` — F-01 probe, race duyệt đôi, replay transition 100
  đồng thời, idempotency create 100 trùng `clientId`, guard không
  tiêu khoá/phiên bản, tenant oracle mọi verb + replay create chéo
  tenant, probe A->B/B->A.

## Kỳ vọng executor (đội B) — chưa đo được, BLOCKED

Khi executor + bảng execution lên, các ca sau phải chạy trên cùng
harness này (mở rộng, không nới kỳ vọng):

1. 100 lần trùng idempotency key cùng payload đồng thời = đúng 1
   thực thi, 99 replay nguyên kết quả; khác payload = 409.
2. Guard/assert chặn không tiêu khoá: sửa dữ liệu rồi gửi lại cùng
   khoá phải thực thi được.
3. Hành động nhiều bản ghi khoá theo `lockAll` id tăng dần + retry
   có trần: A->B đối B->A không deadlock, không 5xx, hiệu ứng đúng
   một lần.
4. Bước hỏng giữa chừng rollback toàn bộ, không change log/audit rác.

## Trạng thái sau hợp nhất 2026-12-24 (integrator, cây merge A+B+C)

- F-01 đóng: migration V35 duy nhất
  `V35__record_change_log_transitioned.sql` (+ V36 execution);
  transition trên PG thật PASS trong race harness.
- F-02 đóng: create 100 trùng clientId = 201x1 + replay 200x99,
  CREATED=1. F-03 đóng: replay chéo tenant 404 thống nhất.
- Mã chốt: thua race duyệt đôi `RECORD_VERSION_CONFLICT` 409;
  cạnh không áp dụng/guard chặn `RECORD_INVALID_TRANSITION` 422;
  trạng thái cuối khoá vòng đời `RECORD_STATE_LOCKED` 409
  (oracle differential/race đã cập nhật theo hợp đồng này).
- Còn BLOCKED tường minh: deadlock executor lockAll nhiều đích
  (chưa thi công), idempotency-key executor qua HTTP (chưa có
  endpoint, cụm C; mức store đo ở DataActionExecutorPgTest),
  appendMovement/số dư nguyên tử (GĐ3).
- Chạy lại trên cây merge (app 18097 + PG 17 riêng, pool 50):
  differential PASS 4/FAIL 0/BLOCKED 1, race PASS 19/FAIL 0/
  BLOCKED 2. RESULTS-2026-12-24.md giữ nguyên làm bằng chứng
  trước hợp nhất trên main 4686e1b.

## Finding mở lúc đội C đo (bằng chứng ở RESULTS-2026-12-24.md)

- F-01 (chặn GĐ2): constraint `record_change_log.op` (V32) thiếu
  `'transitioned'` — transition trên PG thật vỡ 23514, rollback sạch
  nhưng 503. Sửa bằng migration (đội B/integrator), không sửa tay DB
  sản xuất. Race duyệt đôi chỉ có nghĩa sau fix này.
- F-02: create 100 trùng `clientId` đồng thời đúng 1 thực thi
  (CREATED=1) nhưng mã trả sai: nhiều 201, một số 409
  `RECORD_UNIQUE_VIOLATION` thay vì replay 200 (check-then-act ở
  controller + PK race ở store).
- F-03: replay create bằng id của tenant khác trả 409
  `RECORD_VERSION_CONFLICT` (lộ tồn tại), kỳ vọng 404 thống nhất như
  mọi verb chéo tenant khác.
- Lệch thiết kế nhỏ: luồng thua race duyệt đôi nhận 409
  `RECORD_VERSION_CONFLICT` (khoá hàng + kiểm phiên bản trước),
  gd2-design §1 ghi `RECORD_INVALID_TRANSITION`. Cần chốt một mã.
