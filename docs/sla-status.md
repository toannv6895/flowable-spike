# SLA module — trạng thái triển khai

Ngày: 15/12/2026 · PRD: `sla-prd.md` v1.1 (Olivia đã duyệt) · Backlog: SLA-01..09

Module `com.example.spike.sla` trong modular monolith, package
`domain / api / application / infrastructure.persistence / engine`,
mỗi class một trách nhiệm, chuỗi hằng số trong các class constants
(`ErrorCodes`, `SlaTypes`, `CalendarTypes`, `ActionTypes`, `ProblemIds`, ...).

## Done

- **SLA-03 Business calendar** — preset `24_7`, `standard`, `extended`, `plus`,
  `plus_extended`, `sunday`, `sunday_extended` (preset là dữ liệu cấu hình);
  cộng/trừ giờ làm việc, semantics "1 day = 1 ngày làm việc", mốc bắt đầu ngoài
  giờ làm việc nhảy tới interval kế tiếp, timezone theo definition/tenant
  (mặc định `sla.default-timezone=Asia/Ho_Chi_Minh`), DST theo timezone;
  SPI `SlaBusinessCalendar` cho `custom`.
  **Multi-interval (15/12/2026, Olivia duyệt):** mỗi ngày làm việc là danh
  sách khoảng giờ, trừ nghỉ trưa/ca gãy. Definition dùng
  `businessCalendarType=working_week` + field tùy chọn
  `workingWeekIntervals` map weekday -> [{start,end} "HH:mm"] (ví dụ
  MONDAY 08:00–12:00, 13:00–17:00); khi có field này nó thay preset trong
  `businessCalendarValue` (preset, nếu khai, vẫn phải hợp lệ). Preset cũ
  giữ khoảng liền, kết quả không đổi. Validator ép interval hợp lệ,
  start<end, không chồng lấn, ít nhất một ngày làm việc
  (problemId `invalidWorkingWeekIntervals`). "1 day" = tổng giờ làm việc
  của ngày dài nhất. Holiday nửa ngày cắt mọi interval trong ngày.
- **SLA-08 Holiday calendar** — ngày lễ cố định/lặp hằng năm/một lần, nửa ngày
  (offStart/offEnd), theo tenant + region, versioned, CRUD + import CSV/JSON
  qua API; đổi lịch chỉ áp cho due date tính sau, ghi audit. Calendar `24_7`
  bỏ qua holiday (thời gian thực thuần).
- **SLA-01/07 Definition + API** — versioned theo tenant/key, snapshot version
  trên instance, CRUD/versions/validate tại `/api/sla` theo PRD §8;
  validation trên JsonNode thô trả `problemId` theo bộ quan sát trên demo
  (`missingCompletionTimeConfig`, `missingEscalationTimeValue`,
  `missingActionPriorityValue`, ...) cộng kiểm tra enum chặt hơn demo;
  input sai kiểu (ví dụ `action` là object) trả problem, không HTTP 500.
  Tenant isolation mọi endpoint, gồm start-progress/suspend/resume/audit-events
  của instance (tenant khác nhận 404, kiểm chứng ở SlaHttpTest); quản trị cần permission `access-slas`
  (group cùng tên qua header identity hiện có; không header = system/internal
  như `CurrentUserContext`).
- **SLA-02 Runtime task** — extension element
  `<sla:reference key="..." version="..."/>` trên user task BPMN và human task
  CMMN; móc qua event dispatcher của engine (TASK_CREATED/ASSIGNED/COMPLETED),
  không fork engine. Completion due đặt `task.dueDate`, reaction due lưu
  `sla_instance`; initialization/assignment/completion steps (assignment không
  chạy khi assignee đặt lúc tạo; claim + `inProgressStartOnClaim` bắt đầu
  reaction); start-progress; suspend/resume theo PRD §6 (đóng băng, remaining
  working time, resume dời due + tạo lại timer, giới hạn
  `suspendTimeLimitConfig` tự resume + audit, role check
  owner/assignee/candidates/participants).
- **SLA-04 Escalation + action** — escalation before/after reaction/completion
  due (tính theo business + holiday calendar), condition expression
  (`${task.assignee != null}`, biến scope, `authenticatedUserId`), đủ 8 action:
  priority, assignment (8 loại identity), expression, variable, email qua
  `SlaNotificationSender` (bản mặc định ghi audit `EMAIL_QUEUED` vì build chưa
  có SMTP dependency), startProcess/startCase kèm `flwSlaScopeId`/
  `flwSlaScopeType` + inParameters, `sendconversationmessage` stub audit
  `SKIPPED_NOT_IMPLEMENTED`. Action fail ghi audit, không rollback vòng đời task.
- **SLA-09 Case/process scope** — `sla:reference` trên process/case diagram,
  chỉ completion, escalation/audit/breach như task; suspend case không kéo
  task con, audit breach của task con ghi `caseSlaState=...`.
- **SLA-06 Audit cơ bản** — `sla_instance` mang đủ field audit (reaction/
  completion due/actual/actor, claimed, suspended total, breached flags),
  bảng `sla_audit_event` append-only cho step/breach/suspend/email;
  API `GET /api/sla/audit-instances` + `/{id}/events`.
- **SLA-05 UI tối thiểu** — tab SLA trong React frontend: danh sách definition,
  editor JSON + Validate/Deploy, holiday calendar + import CSV, bảng instances
  với Start progress/Suspend/Resume. `tsc` + `vite build` pass.
- Seed definition mẫu `loanApplicationSLA` (completion 4h, `24_7`) như demo.

## Partial / lệch so với PRD

- **Timer không chạy trên Flowable job executor.** Async executor của app đang
  tắt (`flowable.async-executor-activate=false`) và Flowable không có public
  API tạo custom timer job. Timer nằm ở bảng `sla_timer` sau interface
  `SlaTimerScheduler` (poll 1s, claim nguyên tử chống bắn trùng, bền vững qua
  restart). Đổi sang job executor sau này không phải sửa runtime.
- **Email chưa gửi SMTP thật** — interface + audit `EMAIL_QUEUED`; cần thêm
  `spring-boot-starter-mail` + cấu hình SMTP platform để gửi thật.
- **Editor 6 tab (SLA-01) chưa có** — UI hiện là editor JSON có validate;
  editor cấu trúc theo tab thuộc Design module sau này.
- **Work UI đầy đủ (SLA-05) chưa có** — chưa có inbox indicator/countdown/
  header overdue vì chưa có Work module; tab SLA là màn quản trị.
- **Dashboard SLA-06 chưa có** — mới có audit data + API list/events;
  aggregation/chart chờ Reporting epic.
- Timezone cấu hình ở mức definition + mặc định toàn cục, chưa có cấu hình
  timezone riêng theo tenant trong platform.

## Blocked

- Không có blocker kỹ thuật trong sandbox cho phạm vi đợt này. Lưu ý môi
  trường: local Maven repo bị xóa trước đợt này; đã khôi phục dependency bằng
  curl (classpath từ surefire report cũ + parent/BOM pom) vì Java TCP bị chặn.
  `resolve_loop.py` gốc vẫn dùng được nhưng chậm hơn nhiều.

## Not done (ngoài phạm vi đợt này)

- Deploy SLA definition cùng app package (chờ Design module).
- Recalc thủ công due date khi đổi holiday calendar (PRD để phase sau).
- Conversation executor thật cho `sendconversationmessage`.
- Legacy working-day behavior, preset ngoài danh sách PRD.

## Kiểm chứng

`mvn -B -ntp -o -Dmaven.legacyLocalRepo=true test` (JDK 21, Maven 3.9.9 offline):
**59 tests, 0 failures** — 24 test cũ (Service Registry/Data Object/HTTP/spike)
+ 35 test SLA mới:

- `SlaCalendarTest` 19: qua cuối tuần, 1 day = ngày làm việc, Sunday/plus
  preset, holiday full/recurring/half-day, subtract cho escalation, DST
  America/New_York, workingSecondsBetween, 24_7; multi-interval: due qua
  nghỉ trưa (11:00 + 2h lịch 8–12/13–17 → 14:00), bắt đầu trong giờ trưa,
  ca gãy 3 khoảng, cuối tuần + trưa (1 day = 8h), holiday nửa ngày với
  intervals, subtract qua trưa, validator intervals (overlap/ngày sai/rỗng).
- `SlaRuntimeTest` 9: BPMN task dueDate = create + 4h với SLA mẫu, reaction +
  start-progress hủy breach, escalation timer đổi priority + breach marking,
  initialization/completion steps + stub audit, suspend/auto-resume theo giới
  hạn, process scope, CMMN human task + case scope, snapshot version,
  startProcess action truyền scope variables.
- `SlaHttpTest` 7 (MockMvc): tạo/đọc definition, tenant isolation 404
  (gồm instance start/suspend/resume/audit-events của tenant khác),
  thiếu `access-slas` 403, validate problemId + sai kiểu không 500,
  missingCompletionTimeConfig, holiday CSV import, instances list.

Frontend: `npm run build` (tsc + vite) pass. Không khởi động dev stack;
không còn process/port nào bị bật sau test.
