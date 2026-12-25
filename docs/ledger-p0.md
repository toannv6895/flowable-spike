# P0 Ledger — thiết kế và trạng thái

Branch `p0-ledger-20261225`, base `aff10cad` (origin/main
2026-12-25). Quyết định module/cạnh/adopt-vs-build: ADR-0016.

## Mô hình

- **Book** (sổ): phạm vi tenant + bookKey; hàng sách là khoá tuần
  tự hoá ghi (seq gapless, hash chain, race đóng kỳ).
- **Account/Dimension/DimensionValue/Template**: định nghĩa generic
  của tenant, active/inactive; dimension có `requiredOnPost` và
  `sensitive` (mask khi đọc, lọc theo dimension nhạy cảm cần quyền
  riêng).
- **Period**: OPEN → CLOSED → LOCKED; CLOSED → OPEN là reopen bắt
  buộc lý do + quyền admin + version; LOCKED là cuối. Kỳ không
  chồng lấn trong một sách. Mọi chuyển trạng thái ghi
  `ledger_period_event` append-only + audit.
- **Journal**: ≥2 chân, amount > 0, cân bằng debit=credit theo
  từng currency (không bù chéo currency), effectiveDate thuộc kỳ
  OPEN, postingDate riêng (bi-temporal), sourceType/sourceId để
  truy nguồn, kind NORMAL/OPENING/ADJUSTMENT (bắt buộc lý do)/
  REVERSAL (chỉ qua lệnh đảo, một journal đảo tối đa một lần).
- **Append-only**: không API sửa/xoá; PostgreSQL trigger chặn
  UPDATE/DELETE journal/dòng/dimension/sự kiện kỳ/đối soát.
- **Idempotency**: unique (tenant, book, idempotencyKey) + payload
  hash; cùng khoá cùng payload trả journal cũ, khác payload 409.
- **Số dư**: suy từ dòng journal, as-of theo effectiveDate và/hoặc
  seq, lọc dimension; trial balance net theo currency phải 0.
  Không bảng số dư sửa được.
- **Đối soát**: so số kỳ vọng (hệ ngoài) với số suy từ journal hai
  chiều, lưu run + finding append-only.
- **Hash chain**: entryHash = sha256(prevHash + canonical journal),
  verify recompute toàn sách; audit hợp nhất ghi cùng transaction.
- **Quyền**: `ledger:*` qua RBAC scope tenant > book; deny tường
  minh thắng; thiếu identity 403; tenant lấy từ actor.

## API

`/api/ledger/books...` — books, accounts, dimensions(+values),
periods(+transition/events), templates(+post), journals
(+reverse), balances, trial-balance, reconciliation, chain/verify.
Không endpoint sửa/xoá journal hay ghi số dư.

## Element/Page/Form

Element `ledgerHistory` (display, both scope) bind book/account/
source, đọc journal thật; action ghi qua template
(`ledger:template:post`) với properties book/template/dimension.
Element không tự ghi số dư.

## Carry-over đã biết

- Seed role ledger + bỏ fallback operator legacy.
- PostgreSQL integration test trigger/race trên PG thật (H2 test
  hiện tại không có trigger).
- Opening balance workflow/import, FX/revaluation, allocation,
  recurring journal, báo cáo tài chính: ngoài P0, template khai.
- Số Flyway V68 kiểm lại khi hợp nhất với branch song song.

## Lát dọc đóng kỳ (2026-12-25, branch finance-period-close-20261225)

Trên lõi P0 ở trên, không đổi hợp đồng cũ (constructor cũ giữ
nguyên, hash chain journal cũ không đổi vì tỷ giá chỉ vào
canonical khi có):

- **Functional currency theo sách** (mặc định VND, khai tường
  minh khi tạo sách): cân bằng debit = credit kiểm theo số quy
  đổi functional. Chân ngoại tệ bắt buộc `exchangeRate`, số
  functional = amount × rate (HALF_UP 2 thập phân) lưu trên
  chân; thiếu tỷ giá hoặc lệch quy đổi bị chặn fail-closed.
  Trial balance `balanced` theo functional, vẫn trả
  `netByCurrency` số gốc. Mẫu journal mang tỷ giá theo chân.
- **Đóng kỳ lập lịch idempotent**: `ledger_close_run` theo
  `runKey` (cùng khoá + payload trả run cũ, khác payload 409),
  `scheduledFor` + `execute-due` chạy run tới hạn; chạy lại run
  COMPLETED trả kết quả cũ, không journal trùng. Điểm gắn với
  module schedule: handler gọi execute/execute-due với runKey
  làm khoá idempotency (chưa hợp nhất hai branch).
- **Kết chuyển generic**: luật `source -> clearing (+dimension)`
  do template khai; mô phỏng số dư theo thứ tự luật nên chuỗi
  doanh thu/chi phí -> 911 -> 421 đúng trong một journal
  `CLOSING` hiệu lực ngày cuối kỳ. Mọi kiểm tra (kỳ OPEN, cân
  đối functional, tài khoản/dimension còn hoạt động, chưa có
  lần đóng hoàn tất, dimension bắt buộc) chạy trước khi ghi:
  không đạt = run FAILED kèm findings, kỳ giữ OPEN, không
  journal (fail-closed). Đạt = journal kết chuyển (nếu có số
  dư) + OPEN→CLOSED (+→LOCKED nếu `lockAfterClose`) + audit
  cùng transaction. Kỳ LOCKED ghi/đảo vào bị chặn; đảo journal
  kết chuyển đi sang kỳ OPEN kế tiếp, kỳ cũ vẫn khoá.
- **Báo cáo dimension**: `GET .../reports/dimension` theo
  functional currency, chân chưa gắn vào dòng riêng, tổng dòng
  đối chiếu tổng cân đối phát sinh cùng phạm vi
  (`reconciled`), dimension nhạy cảm cần quyền riêng.
- **Gói template TT133/TT99** (`ledger-templates/tt133-tt99.json`,
  31 tài khoản rút gọn, 4 dimension, 12 luật kết chuyển theo
  chi nhánh): `POST /api/ledger/template-packs/{pack}/apply`
  tạo sách nếu chưa có, chỉ thêm định nghĩa thiếu (áp lại
  idempotent), lệch functional currency bị chặn 409. Chế độ kế
  toán nằm trong dữ liệu gói, core vẫn business-blind.
- Quyền mới `ledger:close:view|create|execute` (execute nhạy
  cảm). Flyway V72 (tránh V68–V71 của branch song song; kiểm
  lại số khi hợp nhất).

Carry-over: hợp nhất với `p0-schedule-20261225` (handler gọi
execute-due, hai branch cùng chiếm V68), PostgreSQL integration
test trigger/race, FX revaluation cuối kỳ, kết chuyển theo
nhiều dimension khác nhau trong một chuỗi (hiện bị chặn
fail-closed), seed role ledger bỏ fallback operator.
- Baseline kiến trúc: `apiSurfaceLedgerPublicMembers` 38 -> 53
  (đo exact bằng ArchitectureRatchetTest) cho API đóng kỳ/báo
  cáo dimension/gói template; không cạnh dependency module mới
  (chỉ thêm Jackson databind cho loader gói, đã có trong
  import-artifact).
