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
| B. Executor + execution/idempotency | module mới hoặc `recordstore` application, migration V36 execution | targeted + differential + arch |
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

## 5. Lát B executor đã thi công (2026-12-24, branch core-gd2-executor)

Finding QA đối kháng xử lý trước executor: F-01 migration V35 nới
constraint `record_change_log_op_check` thêm `transitioned` (+ cột
`execution_id/status_from/status_to`, tên constraint xác nhận trên
PostgreSQL 17 thật); F-02 R0 unit-of-work — `JdbcRecordStore.inTx`
tham gia giao dịch Spring ngoài qua DataSourceUtils, không
commit/rollback, rollback ngoài để lại 0 bản ghi/change log (test
PG); F-03 khoá vòng đời mọi đường ghi (trạng thái cuối:
`RECORD_STATE_LOCKED` cho sửa/xoá/dòng con/quan hệ/cascade/detach)
+ `callerGroups` trên cạnh + SoD bằng guard; F-04 guard ngữ cảnh
đầy đủ (trường hệ thống, `sum` dòng con thật, reference một cấp
kiểm sàn loại đích) và publish fail-closed khi kiểu guard UNKNOWN;
F-07 chốt một mô hình phân quyền giao nhau fail-closed ở ADR-0003
(capability D-G2-1 không áp dụng GĐ2).

Executor trong `recordstore` (không module mới, tránh trigger C4):
bước khai báo create/update/delete/transition/assert + `when`,
một giao dịch cho execution + bước + change log, execution record
V36, idempotency khoá bắt buộc (replay cùng payload, 409 khác
payload, assert/guard hỏng không tiêu khoá), trace. Tạo trùng
clientId đồng thời replay qua ON CONFLICT (đội C F-02), replay id
tenant khác 404 (F-03), thua race transition
`RECORD_VERSION_CONFLICT` 409 / cạnh không áp dụng
`RECORD_INVALID_TRANSITION` 422.

Chưa làm ở lát B: định nghĩa hành động publish (cụm A ánh xạ sang
`DataActionCommand`), HTTP/nút hành động (cụm C), startProcess/
signal/bot qua outbox (GĐ4), dry-run, forEach, lockAll nhiều đích
(khoá đích chính + từng đích bước), job dọn retention. GĐ2 vẫn
PARTIAL theo §4.

## 6. Lát A publish/HTTP/dry-run đã thi công (2026-12-24, branch core-gd2a-publish-http-dryrun)

Định nghĩa hành động publish từ DB trong `recordstore` (cùng chỗ
executor lát B, không module mới tránh trigger C4; lệch bảng cụm
§3 ghi tại đây): bảng `data_action_definition` V37 vòng đời
draft → validate → publish đóng băng + `contentHash` SHA-256 →
retired, một draft duy nhất mỗi (tenant, actionKey) như
`record_definition`. Bước dùng chung hình dạng
`DataActionCommand.Step` (JSON `kind` assert/create/update/
delete/transition, fieldValue literal/input/expression/step) —
một hình dạng duy nhất cho định nghĩa và executor. Validate
publish: cấu trúc bước (trần 50, stepId duy nhất, đích), đầu vào
khai báo (InputRef phải khai, đầu vào lạ/thiếu bắt buộc bị từ
chối khi thi hành), biểu thức parse sạch (engine vắng = chặn),
loại chạm tới đã publish. Sửa draft/publish/retire chỉ admin
tenant; đọc bản published theo quyền gọi, ngoài quyền
`ACTION_NOT_FOUND` 404 thống nhất; thi hành vẫn giao nhau sàn
loại GĐ1 ở executor (ADR-0003).

HTTP `/api/record-actions/**` (mappings 594 → 606): draft CRUD,
validate, publish, retire, versions, `POST /{key}/execute`
(header `Idempotency-Key` bắt buộc), `POST /{key}/dry-run`,
`GET /executions/{id}`, `GET /available?targetTypeKey=` cho nút
hành động. Thân execute chỉ mang đích + đầu vào, bước chỉ từ
định nghĩa đã publish. Ghim `version` thi hành đúng bản đã
publish đó (kể cả đã bị thay thế) chừng nào còn bản hiện hành;
retire gỡ bản hiện hành là công tắc tắt mọi thi hành mới.

Dry-run: bước chạy thật trong một giao dịch (guard/assert/
quyền/khoá hàng như thi hành thật) rồi rollback toàn bộ — không
execution record, không change log, không tiêu khoá idempotency
(khoá tổng hợp riêng, id bản ghi tạo dự báo không trùng lần chạy
thật); kết quả `status=DRY_RUN, dryRun=true` là tập ghi dự báo
theo dữ liệu lúc xem trước, bước bị chặn ném cùng lỗi thi hành
thật. Frontend tối thiểu: client `api/recordActions.ts` +
component `RecordActionButtons` (Btn secondary text-only + ghost
"Chạy thử", khoá idempotency theo ý định bấm) — chưa có màn
hình bản ghi để gắn, mount khi builder/màn hình bản ghi tới
(GĐ6), không tuyên bố đã hiện trên UI sản phẩm.

Bằng chứng: unit service 4/4, PostgreSQL 17 thật
`DataActionPublishPgTest` 2/2 (publish/execute/replay/dry-run
đếm hàng không đổi/guard chặn không ghi/retire/tenant) +
executor regression 9/9, HTTP probe `qa/gd2/gd2a_http_probe.py`
21/21 trên app profile postgres cổng riêng, targeted
expression/recordmodel/recordstore/dataobject PASS, arch-gate
PASS (baseline delta đo đúng ghi ở đầu
`architecture-baseline.txt`, integrator duyệt khi merge),
inventory mappings 606, frontend vitest recordActions + ui PASS
(i18n 1 lỗi tồn đọng sẵn trên main `form.exprTempOutsideForm`,
đã sửa ở hợp nhất A+B §7), tsc PASS. Chưa làm ở lát A: test
headless given/when/then trong định nghĩa, diff version,
startProcess/signal/bot outbox (GĐ4), builder UI; forEach,
lockAll, job dọn retention thuộc cụm B, hợp nhất ở §7. GĐ2 vẫn
PARTIAL theo §4.

## 7. Hợp nhất A+B lên main (2026-12-24, integrator)

Cụm B forEach một cấp / lockAll nhiều đích / retention execution
(`core-gd2b-foreach-lock-retention` `57626c1`, báo cáo
`gd2b-foreach-lockall-retention-2026-12-24.md`) hợp nhất trước
(`49aeacd`), cụm A publish/HTTP/dry-run (`56a8e7f`) hợp nhất sau
trên main `aedc0b3`. Xung đột văn bản duy nhất
`architecture-baseline.txt`, giải theo số đo thật trên cây hợp
nhất: crossModuleImports 949, kernelImports 109,
apiSurfaceRecordstore 12/34 (A 12/33 + B +1 member),
frameworkApiRecordstore 6, recordstore->expression 12, không
module/cạnh mới, bidirectionalPairs 0.

Xung đột ngữ nghĩa auto-merge không bắt, integrator nối tối
thiểu: (1) publish validation đệ quy vào bước trong của
`ForEachStep`, nguồn `inputArray` phải là đầu vào đã khai, loại
bước trong phải đã publish (cấu trúc forEach vẫn do
`DataActionPayloads.validate` chặn); (2) JSON kind
`forEach`/`inputArray`/`childCollection`/`item` đăng ký cùng
quy ước payload hash của cụm B, để định nghĩa forEach đi qua
HTTP + lưu DB + đọc lại thi hành được; (3) fake executor trong
test retention cụm B bổ sung `dryRun` của cụm A. Test nối mới
trong `DataActionDefinitionServiceTest` (validate/publish
forEach hai nguồn, JSON round-trip, nguồn chưa khai + loại chưa
publish bị chặn). Một dòng thuật ngữ i18n tồn đọng sẵn trên main
(`form.exprTempOutsideForm`: form -> biểu mẫu) sửa kèm vì
messages.ts đã nằm trong diff hợp nhất.

Bằng chứng trên cây hợp nhất (EC2 riêng, PostgreSQL 17 container
riêng, không đụng stack UI Gate 8080/5173): arch-gate PASS
(ratchet + DependencyGraph + check-index 224 cạnh); targeted
expression/recordmodel/recordstore/dataobject PASS, trong đó
publish PG 2/2, forEach/lock/retention PG 14/14, executor PG
9/9, service 5/5; inventory mappings 606 (Step7Freeze 5/5);
boot profile postgres DB trống migrate V1-V37 health UP; HTTP
probe cụm A 21/21 + probe hợp nhất
`qa/gd2/gd2ab_foreach_http_probe.py` 12/12 (publish forEach qua
HTTP, dry-run, execute, replay cùng id, validate nguồn chưa
khai bị chặn); differential GĐ2 PASS 4 / FAIL 0 / BLOCKED 1
(appendMovement/số dư nguyên tử là carry-over GĐ3 tường minh);
frontend vitest phần chạm 32/32, tsc PASS.

GĐ2 vẫn PARTIAL theo §4: quyết định D1/D3, wedge/người thiết kế
thật (D8), startProcess/signal/bot outbox (GĐ4), test headless
given/when/then trong định nghĩa, diff version, builder/màn hình
bản ghi để gắn nút hành động (GĐ6), retention theo định nghĩa
30-365 ngày (hiện cố định 90 ngày), biểu thức `$item`,
businessKey/externalId theo phần tử forEach, StepRef tới tập
forEach đã tạo. Không tuyên bố đóng GĐ2.
