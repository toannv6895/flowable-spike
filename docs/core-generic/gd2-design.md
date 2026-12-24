# GĐ2 core generic — hành động khai báo + máy trạng thái (thiết kế + lát 1)

Ngày 2026-12-24. Trạng thái: **thiết kế đóng băng hợp đồng, lát 1 đã
thi công qua cổng; GĐ2 chưa xong** — không tuyên bố đóng GĐ2.
Nền: GĐ1 đã hợp nhất lên main (migration V32–V34), verdict GĐ1 vẫn
PARTIAL (quyết định D1–D4 + promotion50/predicate trên máy đo thật
còn mở, `gd1-decision-pending.md`, `gd1-gate3.md`).

## 1. Hợp đồng đóng băng trước khi chia cụm song song

Nguyên thuỷ trung tính nghiệp vụ (kế thừa spike GĐ0 `gd0-action.md`,
ba tinh chỉnh bắt buộc đã ghi): bước `create / update / transition /
assert / startProcess` ở GĐ2; `appendMovement / forEach /
reverseMovementsOf` thuộc GĐ3 (movement/rollup) — GĐ2 không xây
trước. Không vòng lặp tự do; `forEach` một cấp khi tới GĐ3. Cổng
`when` một biểu thức boolean trên bước, không else/lồng (lát sau).
Phân bổ có thứ tự (allocation FIFO/FEFO/vắt kỳ) là ranh giới ngoài
khai báo, không đưa vào GĐ2.

Bất biến thi hành:

1. **Chiếm trạng thái trước, hiệu ứng sau**: `transition` là bước
   đầu của hành động duyệt; UPDATE có điều kiện
   `status IN (from) AND row_version = ?` trong cùng giao dịch với
   mọi hiệu ứng — hai luồng cùng duyệt, một thắng, luồng thua chạm
   `RECORD_INVALID_TRANSITION`, không hiệu ứng rác.
2. **Một giao dịch cho một lần thi hành hành động** (trừ
   `startProcess` qua outbox, GĐ4 relay): assert/guard hỏng =
   rollback toàn bộ, change log ghi cùng giao dịch.
3. **Idempotency**: `clientId` (UUIDv7 client sinh) + payload hash
   trên bảng execution (lát 2): trùng id cùng payload = replay kết
   quả, khác payload = 409. Chưa có bảng execution ở lát 1 —
   transition đơn lẻ dựa rowVersion chống lặp.
4. **Guard/assert là biểu thức v2** đánh giá phía server trên dữ
   liệu đã chuẩn hoá; guard không boolean true = chặn, thông điệp
   nêu cạnh + trạng thái hiện tại. Ngữ nghĩa biểu thức theo D1 chờ
   chốt — guard dùng đúng evaluator hiện hành, chốt D1 khác thì
   sửa corpus/spec cùng diff như GĐ1.
5. **Phân quyền**: sàn GĐ1 (tenant + allowedGroups, fail-closed)
   áp cho mọi bước; row-predicate theo D3 chưa chốt nên dữ liệu
   nhiều chi nhánh chưa vào trước khi chốt D3-A hoặc tuyên bố D3-B.

## 2. Lát 1 đã thi công (máy trạng thái)

- `StateTransition` trên `RecordTypeDefinition.transitions`
  (tương thích ngược: constructor GĐ1 giữ nguyên, JSON cũ thiếu
  khoá = rỗng; canonical hash chỉ thêm khoá khi có cạnh — hash
  định nghĩa GĐ1 không đổi).
- Validator: tên cạnh, trạng thái nguồn/đích, trùng tên, tự vòng
  một trạng thái, guard parse + type-check BOOLEAN, fail-closed
  khi máy biểu thức chưa sẵn sàng.
- `RecordStore.transition` + JDBC nguyên tử (điều kiện status +
  row_version trong UPDATE), guard trước khi chiếm, change log
  `TRANSITIONED` cùng giao dịch, stub H2 trả 503 như GĐ1.
- HTTP `POST /api/records/{typeKey}/instances/{id}/transitions/{name}`
  (mappings 593 -> 594), body `{rowVersion}`.
- Test: `StateTransitionTest` (validator + hash ổn định GĐ1 +
  guard fail-closed) trong cổng targeted recordmodel/recordstore/
  dataobject + arch-gate. Chưa đo transition trên PostgreSQL thật
  qua HTTP (máy local Java bị sandbox chặn socket dữ liệu — cùng
  blocked gate3); SQL nguyên tử theo đúng pattern update/delete
  đã đo ở gate1/gate2.

## 3. Cụm song song cho lát tiếp theo (hợp đồng ở §1 đóng băng)

| Cụm | File sở hữu rời nhau | Cổng |
|---|---|---|
| A. Action definition + validator | `recordmodel/api/ActionDefinition*`, validator hành động, canonical | targeted recordmodel + arch |
| B. Executor + execution/idempotency | module mới hoặc `recordstore` application, migration V35 execution | targeted + differential + arch |
| C. HTTP + frontend nút hành động | `recordstore/http`, frontend formspike | vitest/tsc + mappings + screenshot |
| D. QA đối kháng | `qa/gd2/*` kịch bản 3 miền GĐ0 + miền lạ | given/when/then, race duyệt đôi |

Một integrator duy nhất hợp nhất + push main; các cụm không push
main trực tiếp. Cổng QA không rút gọn: targeted + arch-gate +
credential scan mỗi lát; assurance lane cho idempotency/phân quyền/
trạng thái lõi (vote + retest như thường trực).

## 4. Điều kiện đóng GĐ2 (chưa đạt)

Executor đủ bước GĐ2 trên PostgreSQL thật, idempotency execution,
differential 3 miền + miền lạ, race duyệt đôi đo thật, quyết định
D1/D3 chốt hoặc tuyên bố vận hành tường minh, wedge/người thiết kế
thật (D8) vẫn là cổng mở rộng — thiếu một mục thì GĐ2 giữ PARTIAL.
