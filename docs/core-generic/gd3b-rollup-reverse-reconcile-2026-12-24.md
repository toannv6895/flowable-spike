# GĐ3 cụm B — rollup + đảo ngược movement + đối soát + appendMovement đa đích

Ngày: 2026-12-24. Nền: main `1b2f7d8`, nhánh
`core-gd3b-rollup-reverse-reconcile`. Thiết kế neo:
`core-gd3-design` 01–06 (hợp đồng, schema/bất biến, rollup, đảo
ngược/đối soát). Core generic, không khái niệm ERP: loại/trường do
người thiết kế khai, nghiệm thu trên 3 miền (kho tài nguyên dùng
chung, hạn mức phép + hạn mức có guard override, dự án/giờ công +
nhóm/thành viên + đơn/dòng con).

## Đã thi công

- **Định nghĩa trường** (`FieldDef.movement/rollup`, additive, JSON
  cũ đọc null): movement `scale/minBalance/maxBalance/guard/
  guardMessage/allowGuardOverride/reversalGuard`; rollup
  `sourceKind(inverseReference|childCollection|relation)/
  sourceTypeKey/referenceField|childField|relationKey/function
  (count|sum|avg|min|max)/sourceField/filter/scale`. Validator
  publish ép một trường một nguồn sự thật (movement/rollup/computed/
  thường loại trừ), scale 0..10, biên chứa 0, guard/filter parse +
  type-check BOOLEAN fail-closed, filter không `$now`/không đọc
  trường movement/rollup của nguồn, nguồn rollup không phải
  movement/rollup, trần 8 movement + 8 rollup/loại, gương tự cấp
  slot promotion tính vào trần slot (D3-2). Compatibility: đổi
  nguồn sự thật/hàm/nguồn/filter/siết biên/giảm scale/đổi guard là
  breaking; nới biên/tăng scale additive.
- **Schema V38**: `record_movement` chỉ-ghi-thêm (trigger chặn
  UPDATE/DELETE, unique một đảo ngược, unique một OPENING, unique
  execution-step, CHECK delta≠0/before+delta=after/kind↔reversal_of/
  override+adjustment cần lý do), `record_balance_state` (snapshot
  biên cứng + CHECK), `record_rollup_state` (value + aux_sum/
  aux_count), `record_reconciliation_run/finding`.
- **appendMovement đa đích/đa trường nguyên tử**: bước executor
  `appendMovement` (targetKind self/explicit/reference/key
  create-or-get/item/itemReference trong forEach) và
  `reverseMovementsOf`; forEach gom mọi phần tử một lần gọi store.
  Giao thức: tiền-khoá hàng đích theo id, rồi hàng số dư theo
  (đích, trường); guard `$balanceBefore/$balanceAfter/$delta/
  $target` đánh giá dưới khoá; cập nhật có điều kiện biên trong
  WHERE + CHECK; delta 0/vượt scale/tràn bị từ chối, không làm tròn
  ngầm; guard chạy tuần tự theo thứ tự lệnh (6+6 trên 10 chặn dòng
  hai); gương data+slot+row_version+change log cùng giao dịch;
  computed đọc gương tính lại cùng lần ghi. Override guard cần đủ
  khai quyền + thuộc nhóm + lý do, không vượt biên cứng. Mã lỗi ổn
  định theo thiết kế 01 §5, thông điệp tiếng Việt có con số
  (guardMessage nội suy).
- **Đảo ngược**: toàn tập NORMAL chưa đảo của chứng từ nguồn, thứ
  tự ngược seq, delta phủ định, `reversal_of` liên kết, dòng gốc
  bất biến; `NOTHING_TO_REVERSE`/`ALREADY_REVERSED`/
  `REVERSAL_OF_REVERSAL` phân biệt; guard đảo theo
  `reversalGuard`; đảo một dòng đơn lẻ cần lý do. Xoá mềm đích còn
  số dư → `BALANCE_NOT_ZERO`; xoá chứng từ còn biến động chưa đảo
  → `SOURCE_HAS_MOVEMENTS`. Ghi thường chạm trường movement/rollup
  khác giá trị hiện tại → 400 readonly, trùng giá trị qua êm (D3-3).
- **Rollup duy trì tăng dần** trong giao dịch ghi nguồn ở cổng store
  duy nhất (create/update/delete/restore/transition đổi status/
  đổi reference/reparent/detach/replaceRelations/recompute computed
  cha): COUNT/SUM/AVG delta O(1) (AVG aux sum+count, rỗng
  count/sum=0, avg/min/max=null, null không vào sum/avg/min/max vẫn
  vào count), MIN/MAX O(1) khi thêm/tăng cực trị và quét lại tập
  nguồn dưới khoá khi mất cực trị (trần 10.000 nguồn/cha). State
  sinh lúc tạo cha; cha cũ chưa có state thì tính lại toàn phần
  thay vì áp delta lên nền không biết. Đồng bộ, không eventual.
- **Đối soát số dư vs tổng delta** (chỉ admin tenant): khoá hàng
  state của phạm vi nên ghi song song không tạo lệch giả; kiểm
  sum_vs_state, mirror_vs_state, chain_break (chuỗi before/after +
  last_movement_seq), bound, reversal_delta; watermark seq ghi vào
  run. Lệch biến động không tự sửa: người vận hành chọn tin biến
  động (đặt lại state/gương) hoặc tin số dư (ghi ADJUSTMENT), cả
  hai bắt buộc lý do + audit. Rollup đối soát tính lại từ nguồn,
  tự sửa dưới khoá kèm finding `auto_repaired`.
- **API đọc/vận hành**: `GET .../instances/{id}/movements`
  (cursor seq), `GET .../balances`, `GET
  .../rollups/{field}/sources` (nguồn ngoài quyền thì ẩn dòng, nêu
  `sourcesHidden`), `POST /api/records/reconciliation/runs`,
  `POST .../reconciliation/findings/{id}/repair`. Ghi biến động chỉ
  qua hành động khai báo, không endpoint sửa số dư trực tiếp.
- Biểu thức: `EvalContext.variables` + `$balanceBefore/
  $balanceAfter/$delta/$target/$source/$item` ở evaluator và
  type-checker (schema của đích/nguồn/phần tử).

## Kiểm chứng (PostgreSQL 17 thật trên EC2 chung)

- `MovementRollupPgTest` 8/8: đa trường nguyên tử + guard/readonly,
  forEach đa đích 6+6 rollback toàn bộ + dry-run + idempotency
  replay + huỷ đảo ngược + đảo lần hai/đảo của đảo + trigger
  append-only, đua 7+7 đúng một qua, create-or-get theo khoá,
  guard override thiếu quyền/lý do, hạn mức phép duyệt/huỷ qua
  hành động, rollup inverseReference filter status + reparent +
  xoá/khôi phục + cực trị quét lại + giải thích nguồn, rollup
  relation + childCollection, đối soát cố ý làm lệch state/gương
  rồi sửa cả hai đường + rollup tự sửa.
- `MovementRollupValidatorTest` 5/5.
- Hồi quy module chạm: expression 12, recordmodel 45, recordstore
  69 — xanh toàn bộ (3 test PG cũ bổ sung V38 vào danh sách
  migration áp tay). Toàn app `test-compile` xanh.

## Chưa làm / carry-over tường minh

- Benchmark cha nóng/đích nóng + đối soát 1M/10M (W1–W11) chưa đo;
  đường thoát sharded counter/eventual chưa xây theo thiết kế.
- Đối soát chạy một lượt toàn phạm vi, chưa chia lô 5.000 +
  resumable + lịch nền hằng đêm; API chạy tay đã có.
- Backfill rollup trường mới cho loại đã có dữ liệu: state lười +
  tính lại toàn phần khi maintenance chạm cha, chưa có job backfill
  trạng thái building/ready riêng.
- Migration trường thường → movement sinh OPENING hàng loạt chưa
  có job; OPENING đơn lẻ qua bước appendMovement đã có.
- Builder/UI cho movement/rollup là GĐ6; frontend chưa có bề mặt
  khai báo, API + định nghĩa JSON là bề mặt hiện tại.
- Vai DB INSERT-only cho record_movement ở staging/production
  (D3-7) chưa tách; trigger append-only áp mọi nơi.
- Lọc chi tiết lỗi guard theo quyền trường (GĐ5) chưa đóng; sàn
  quyền mức loại là cổng hiện tại.
