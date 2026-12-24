# ADR-0003: Phân quyền executor GĐ2 (giao nhau, fail-closed) và vị trí executor

Ngày: 2026-12-24. Người quyết: đội B core generic GĐ2 (executor),
theo finding QA đối kháng F-07. Trạng thái: hiệu lực cho lát executor
GĐ2; xét lại ở GĐ5 (phân quyền hàng/trường) hoặc khi có wedge thật
chứng minh mô hình capability là cần thiết.

## Bối cảnh

Hai hợp đồng GĐ2 mâu thuẫn phân quyền:

- `docs/core-generic/gd2-design.md` §1.5 (đã vào main cùng lát 1):
  sàn GĐ1 (tenant + `allowedGroups`, fail-closed) áp cho mọi bước.
- Thiết kế song song `01-hop-dong-dataaction.md` mục 6 / D-G2-1:
  hành động là capability — người gọi chỉ cần quyền gọi, phạm vi dữ
  liệu do định nghĩa đã publish cấp, không mượn `allowedGroups` của
  người gọi trên từng loại đích.

Chạy cả hai cách hiểu cùng lúc là lỗ phân quyền: một đường ghi bỏ
qua sàn loại trong khi đường kia ép, và QA không có oracle duy nhất.

## Quyết định

1. **Một mô hình duy nhất ở GĐ2: giao nhau (intersection),
   fail-closed.** Actor phải thoả đồng thời:
   - quyền gọi: thuộc `callerGroups` của hành động (rỗng = chỉ admin
     tenant) và, với bước transition, `callerGroups` của cạnh (rỗng =
     thừa hưởng sàn loại, giữ tương thích lát 1);
   - sàn loại GĐ1 trên **mọi** loại bản ghi bị chạm (đọc đích, tạo,
     sửa, xoá, transition, reference trong guard): tenant của actor +
     `allowedGroups` của loại, ngoài quyền = `RECORD_NOT_FOUND`
     thống nhất như GĐ1.
   Không có đường capability bỏ qua sàn loại ở GĐ2. Hệ quả chấp nhận:
   người duyệt chạm loại mình không có quyền sẽ bị chặn; cấp quyền
   loại tường minh cho nhóm duyệt thay vì nới executor.
2. **Executor nằm trong `recordstore`** (`recordstore.api` +
   `recordstore.application`), không tạo module `dataaction` ở lát
   này: nhóm index "Dữ liệu, nội dung & truy vấn" đã chạm 10 module
   (trigger C4, architect-rules §7, ADR-0002), và executor cần đúng
   giao dịch/unit-of-work của store (R0). Tách module là quyết định
   riêng kèm review gói C khi hợp đồng hành động (cụm A) đóng băng.
3. **Idempotency**: khoá bắt buộc do bề mặt cấp, phạm vi
   `(tenant, actionKey)`; payload hash gồm actor + version + đích +
   input + bước. Trùng khoá cùng hash = replay kết quả đã commit,
   khác hash = 409. Lần chạy bị guard/validate/quyền chặn rollback
   toàn bộ kể cả hàng execution — khoá không bị tiêu, sửa rồi thử
   lại cùng khoá chạy thật.
4. **Vòng đời khoá mọi đường ghi**: trạng thái đích cuối (là
   `toStatus` của một cạnh và không là `fromStatus` của cạnh nào)
   khoá sửa/xoá/quan hệ/thêm dòng con qua mọi đường (CRUD, executor,
   cascade/detach nội bộ) với `RECORD_STATE_LOCKED`. Chuyển trạng
   thái chỉ qua cạnh đã khai.

## Hệ quả

- D-G2-1 (capability) **không** áp dụng ở GĐ2; tài liệu thiết kế
  song song đọc theo ADR này cho phần phân quyền.
- SoD ("người tạo không tự duyệt") diễn đạt bằng guard
  `$record.createdBy != $currentUser` — cơ chế generic, chính sách
  là cấu hình; guard đọc được trường hệ thống, tổng hợp dòng con và
  reference một cấp, và publish fail-closed khi kiểu guard không
  chứng minh được BOOLEAN (UNKNOWN bị chặn).

## Bổ sung 2026-12-24 (finding đội C race/differential)

- Tạo trùng `clientId` đồng thời: đúng một lần tạo thật (201),
  các lần còn lại replay cùng bản ghi (200) qua
  `INSERT ... ON CONFLICT (id) DO NOTHING` + cờ `replayed` từ
  store; controller không check-then-act. Khác payload cùng
  clientId = `RECORD_VERSION_CONFLICT` 409. ClientId của
  tenant/loại khác = `RECORD_NOT_FOUND` 404 thống nhất.
- Mã thua race transition chốt: `RECORD_VERSION_CONFLICT` 409
  (rowVersion đã đổi). `RECORD_INVALID_TRANSITION` 422 dành cho
  cạnh không áp dụng được trên trạng thái hiện tại khi rowVersion
  còn tươi, gồm guard chặn.
