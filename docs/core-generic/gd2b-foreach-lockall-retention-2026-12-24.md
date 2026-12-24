# GĐ2-B — forEach một cấp, lockAll nhiều đích, retention execution

Nền main `c88a31a`, nhánh `core-gd2b-foreach-lock-retention`, EC2
`i-06cd4156cc73737eb`, cây riêng `core-gd2b`, PostgreSQL 17 container
riêng cổng 18106. Cụm file rời đội A (định nghĩa publish): chỉ
`recordstore` api/application/infrastructure/http + test của chúng +
baseline kiến trúc; không sửa constructor `DataActionCommand`/bước cũ
(additive), không HTTP endpoint mới, không migration mới.

## Đã làm

- **forEach một cấp** (D-G2-3): `Step.ForEachStep(stepId, when, source,
  inner)` bọc bước trong create/update/delete/transition; nguồn
  `InputArray(inputName)` (thứ tự gửi) hoặc
  `ChildCollection(parentId|parentStepId|đích chính, childField)`
  (thứ tự `lineNo, id`). Không lồng, không assert trong, không biến
  tích luỹ. Giá trị theo phần tử qua `FieldValue.ItemRef(field|null)`;
  đích update/delete/transition lấy từ phần tử (`id` của map/scalar/
  dòng con), `targetId` hằng và `businessKey/externalId` hằng trong
  forEach bị validator từ chối. Id tạo xác định theo
  khoá idempotency + stepId + chỉ số phần tử. Một phần tử hỏng =
  rollback toàn bộ, khoá không bị tiêu. Mảng rỗng = APPLIED 0 phần
  tử; bước `when=false` không phân giải nguồn/đích.
- **Governor**: phần tử ≤200/bước, bước mở rộng ≤500, bản ghi ghi
  ≤500, bản ghi khoá ≤1.000; vượt = `ACTION_GOVERNOR_LIMIT` nêu số,
  kiểm trước khi áp phần tử đầu tiên của bước.
- **lockAll chống deadlock**: `RecordStore.lockAll(actor, ids)` khử
  trùng, sắp id tăng dần, một câu `SELECT ... WHERE tenant_id=? AND
  deleted_at IS NULL AND id = ANY(?) ORDER BY id FOR UPDATE` (không
  khoá hàng tenant khác); đích ngoài quyền loại bị loại trước khi
  khoá và kiểm lại sau khoá, vắng mặt trong kết quả để caller trả
  NOT_FOUND thống nhất. Executor có pha khoá trước khi ghi: đích
  chính + đích tường minh + cha create + cha/dòng con forEach + đích
  từ mảng đầu vào khoá một lượt; dòng con mới sau pha khoá được khoá
  bổ sung một lượt sắp id. Deadlock/lock_timeout còn sót
  (`40P01`/`55P03` → `ACTION_LOCK_CONFLICT` 409) thử lại tối đa 2 lần
  cùng khoá idempotency với jitter; guard/validate/quyền không thử lại.
- **Retention execution**: `expires_at` chốt lại theo
  `finished_at + 90 ngày` lúc đóng execution;
  `DataActionExecutor.purgeExpiredExecutions(now, batchSize)` xoá theo
  lô chỉ hàng `succeeded` quá hạn, `ORDER BY expires_at ... FOR UPDATE
  SKIP LOCKED`; không xoá hàng chưa succeeded, không xoá change log.
  `ExecutionRetentionJob` (profile postgres) chạy mỗi giờ, lô 1.000,
  tối đa 20 lô/lượt, tắt bằng
  `spike.recordstore.execution-retention.enabled=false`. Sau khi dọn,
  cùng khoá chạy lại thành lần chạy mới (id tạo xác định vẫn chống
  sinh bản ghi thứ hai cho bước create).

## Bằng chứng (PostgreSQL 17 thật)

- `DataActionForEachLockRetentionPgTest` 14/14 +
  `DataActionExecutorPgTest` 9/9 + `DataActionPayloadsTest` 6/6.
  Phủ: tạo cha+dòng nguyên tử + replay + thứ tự lineNo; phần tử hỏng
  rollback + dùng lại khoá; sửa tập con; mảng rỗng; miền thứ hai
  (note theo id) cùng cơ chế; governor 201 phần tử/tập con 201/tập
  khoá 1.200; bước skipped thiếu mảng; lockAll sắp xếp/khử trùng/
  tenant khác + đã xoá vắng mặt; race 10 vòng hai hành động chạm
  X,Y theo thứ tự ngược nhau — cả hai thành công, rowVersion +2 mỗi
  bản ghi, không deadlock; trùng đích delete rollback; đích tenant
  khác NOT_FOUND không đụng dữ liệu; transition forEach guard hỏng
  rollback cả lô; scalar ItemRef; trùng đích update áp 2 lần;
  retention lô 2/1/0, giữ hàng fresh/running + change log, 4 job dọn
  song song xoá đúng 40 không trùng, dọn xong dùng lại khoá chạy mới;
  job tắt/bật vòng lô.
- Targeted recordmodel/recordstore/dataobject/expression (+ phụ thuộc
  reactor, gồm sla 51): BUILD SUCCESS, recordstore 54/54.
- Arch gate PASS sau khi baseline
  `apiSurfaceRecordstorePublicMembers` 25 → 26 (ghi chú trong file,
  chờ architect/integrator review khi merge; không module/cạnh mới).
- Boot PG migrate trống V1–V36 health UP; boot H2 health UP.

## Tồn đọng / quyết định cần integrator

- Retention theo định nghĩa 30–365 ngày: job chỉ đọc `expires_at` đã
  chốt, cụm định nghĩa (đội A) hạ `retentionDays` vào lệnh/định nghĩa
  sau mà không đổi job; hiện cố định 90 ngày.
- `businessKey/externalId` theo phần tử forEach chưa có (validator từ
  chối hằng); cần thì mở rộng `FieldValue` cho hai trường này.
- Biểu thức `$item` chưa có (E0 expression chưa hạ): `when`/assert
  vẫn trên `$record/$input`; giá trị phần tử đi qua `ItemRef`.
- `StepRef`/`parentStepId` không trỏ được bước forEach create (nhiều
  bản ghi); cần tham chiếu tập đã tạo là mở rộng sau.
- qa/gd2 race harness còn BLOCKED lockAll/idempotency HTTP: cập nhật
  oracle thuộc cụm QA/integrator, bằng chứng race ở test PG trên.
- GĐ2 vẫn PARTIAL: định nghĩa publish (đội A), HTTP/nút (đội C),
  dry-run, outbox hiệu ứng (GĐ4) chưa thuộc lát này.
