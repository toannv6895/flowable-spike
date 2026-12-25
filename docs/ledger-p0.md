# P0 Ledger — thiết kế và trạng thái

Branch `p0-ledger-20261225`, base `aff10cad` (origin/main
2026-12-25). Quyết định module/cạnh/adopt-vs-build: ADR-0013.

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
