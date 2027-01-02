# SLA module — trạng thái triển khai

Ngày: 15/12/2026, cập nhật 16/12/2026 (email SMTP + dashboard + timer job executor,
bản copy `flowable-spike-sla-work`, base dev `36bf132`, local only, chưa push) ·
PRD: `sla-prd.md` v1.1 (Olivia đã duyệt) · Backlog: SLA-01..09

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
  notification module (xem mục Email SMTP dưới), startProcess/startCase kèm `flwSlaScopeId`/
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
- **Email SMTP thật (16/12/2026, hợp nhất queue 16/12/2026)** — SLA email
  action enqueue vào queue chung của module `notification` (source `sla`,
  xem `docs/archive/notification-status.md`), cùng sender/cấu hình SMTP duy nhất
  với Lifecycle automation; audit kèm `queueId`. Module
  `com.example.spike.notification`
  (`spring-boot-starter-mail` 4.0.10, `JavaMailSenderImpl` + `MimeMessageHelper`,
  text/html, to/cc, timeouts, STARTTLS/SSL). Cấu hình
  `spike.notification.mail.{enabled,host,port,from,starttls,ssl,local-host}`;
  username/password chỉ nhận `secret://name`
  (`username-secret`/`password-secret`), resolve từ
  `spike.notification.secrets.<name>` hoặc env `NOTIFICATION_SECRET_<NAME>`,
  giá trị plain bị từ chối, secret không vào log/audit (detail lỗi được scrub).
  Audit trung thực: gửi được `EMAIL_SENT`; chưa bật SMTP (mặc định
  `enabled=false`) `EMAIL_QUEUED`; bật mà thiếu host/from, secret sai/không
  resolve được, không người nhận, hoặc SMTP lỗi `EMAIL_FAILED`.
- **Dashboard SLA-06 (16/12/2026)** — `GET /api/sla/dashboard?atRiskWithinHours=4`
  (permission `access-slas`, tenant isolation): KPI total/active/suspended/
  completed/breached/at-risk + breach rate, aggregation by definition và by
  scope, at-risk list (ACTIVE chưa breach, due gần nhất quá hạn hoặc trong
  cửa sổ at-risk, tối đa 50) và recent breaches từ audit (tối đa 20). UI tab
  SLA: hàng KPI icon+số+nhãn ngắn, bảng by definition, danh sách at-risk,
  light flat. Aggregation in-memory theo tenant (đủ ở quy mô spike; scale-out
  là reporting store).
- **Timer hai mode (16/12/2026)** — `sla.timer.mode=poller|flowable-job`
  (mặc định `poller`, hành vi cũ). `flowable-job`: `SlaEngineConfig` đăng ký
  custom job handler `sla-timer` qua `ProcessEngineConfigurationConfigurer`
  (`setCustomJobHandlers` — `addJobHandler` NPE trước init) và bật async
  executor; cờ này là nguồn sự thật duy nhất cho async executor
  (`application.properties` không còn `flowable.async-executor-activate`).
  Schedule tạo timer job thật trong `ACT_RU_TIMER_JOB` qua internal
  `TimerJobEntityManager` (Flowable không có public API tạo custom timer
  job), handler config = id dòng registry `sla_timer`, id job lưu ngược vào
  registry để cancel xoá cả hai; poller tắt ở mode này. Cả hai mode dùng
  chung claim nguyên tử `PENDING→FIRED` (`SlaTimerClaimService`) +
  `onTimerFired` idempotent (breach audit một lần, escalation `hasFired`,
  auto-resume chỉ khi suspended) nên không bắn trùng kể cả khi job retry
  hoặc hai node cùng poll. Poller: lỗi bắn timer reset `PENDING` với backoff
  (`sla.timer.max-attempts=3`, `retry-backoff-ms`) rồi `FAILED` kèm
  `last_error`, không mất timer âm thầm. Flowable-job: claim nằm trong
  transaction của job nên lỗi rollback claim và job retry bắn lại.
  **Migration mode:** dừng app → đổi `sla.timer.mode` → start;
  `migratePendingTimers` lúc `ApplicationReady` tự backfill Flowable job
  cho dòng PENDING thời poller, hoặc xoá job thừa + trả quyền cho poller
  khi quay về `poller`; claim nguyên tử chống bắn trùng trong lúc chuyển.
  Lưu ý: bật `flowable-job` cũng bật async continuation/timer event BPMN
  thường (hình dạng deploy Flowable chuẩn); CMMN async executor không đổi.
- Seed definition mẫu `loanApplicationSLA` (completion 4h, `24_7`) như demo.

## Partial / lệch so với PRD

- **Timer mode mặc định vẫn là `poller`** (giữ hành vi cũ, async executor
  tắt). `flowable-job` đã chạy thật và có test, nhưng chưa được chọn làm mặc
  định — quyết định vận hành (executor chạy cả async job BPMN thường) chờ
  Olivia. Tạo timer job dùng internal API của Flowable 8.0.0
  (`TimerJobEntityManager`), cần kiểm lại khi nâng version engine.
- **Email SMTP chưa chứng minh với server thật ngoài sandbox** — xem Blocked.
  Email lỗi nằm bền vững trong queue chung (`notification_email_queue`,
  status FAILED + audit `EMAIL_FAILED`) nhưng chưa có retry tự động;
  gửi lại là việc của vận hành sau này. Chưa có template email SLA.
- ~~Editor 6 tab (SLA-01) chưa có~~ — đã làm 18/12/2026, xem mục
  "SLA bề mặt" cuối file.
- ~~Work UI đầy đủ (SLA-05) chưa có~~ — indicator/filter/sort đã làm
  18/12/2026, xem mục "SLA bề mặt" cuối file (header overdue tổng vẫn
  chưa có).
- **Dashboard chưa có chart/trend theo thời gian** và aggregation in-memory
  theo tenant; reporting store + biểu đồ thuộc Reporting epic.
- Timezone cấu hình ở mức definition + mặc định toàn cục, chưa có cấu hình
  timezone riêng theo tenant trong platform.

## Blocked

- **SMTP socket thật BLOCKED trong sandbox:** Java localhost TCP bị chặn dữ
  liệu (connect thành công, byte không qua — đã chứng minh bằng raw socket
  probe), nên test hội thoại SMTP thật với fake server local (và GreenMail,
  cùng cơ chế socket) bị skip có điều kiện trong sandbox và chạy ở máy
  dev/CI. Trong sandbox đã chứng minh: fake `JavaMailSender` seam bắt
  `MimeMessage` thật (from/to/cc/subject/html), secret:// enforcement,
  queued/failed/sent audit. `spring-boot-starter-mail` 4.0.10 +
  `spring-boot-mail`/`spring-context-support` đã tải bằng curl vào
  `~/workspace/tools/m2-repository` (Java TCP bị chặn nên Maven offline).

## Not done (ngoài phạm vi đợt này)

- Deploy SLA definition cùng app package (chờ Design module).
- Recalc thủ công due date khi đổi holiday calendar (PRD để phase sau).
- Conversation executor thật cho `sendconversationmessage`.
- Legacy working-day behavior, preset ngoài danh sách PRD.

## Kiểm chứng

Đợt 15/12/2026: `mvn -o test` **59 tests, 0 failures** (calendar/runtime/HTTP
như mô tả ở bản trước của tài liệu này).

Đợt 16/12/2026 (email/dashboard/timer, bản copy `flowable-spike-sla-work`,
base dev `36bf132`, local only):

- Full suite offline (`JAVA_HOME=~/workspace/tools/jdk-21.0.13.1+2`,
  Maven 3.9.9, `-o -Dmaven.legacyLocalRepo=true
  -Dmaven.repo.local=~/workspace/tools/m2-repository`):
  **260 tests run, 0 failures, 0 errors, 4 skipped, BUILD SUCCESS**
  (trước test migration; sau đó targeted thêm migration).
  Skipped gồm 1 test SMTP socket BLOCKED sandbox (dưới) + 3 broker
  Kafka/Rabbit sẵn có.
- Targeted sau migration: `SlaTimerFlowableJobTest` 4 +
  `SlaTimerPollerTest` 4 + `SlaDashboardTest` 2 = **10/10 PASS**
  (tổng suite kỳ vọng 261).
- `SmtpEmailSenderTest` 7: 6 PASS (queued khi tắt, FAILED khi thiếu
  host/from, plain password bị từ chối không echo, secret không resolve
  được, fake transport bắt MimeMessage thật html/to/cc, lỗi SMTP scrub
  password), 1 SKIPPED/BLOCKED (hội thoại SMTP socket thật — Java localhost
  TCP bị sandbox chặn dữ liệu; test tự probe và skip, chạy ở máy dev/CI;
  GreenMail cùng cơ chế socket nên cũng BLOCKED tại đây, không thêm
  dependency test).
- `SlaEmailNotificationSenderTest` 1: enqueue queue chung (source `sla`,
  cc/bodyType/body nguyên văn) + audit EMAIL_SENT/QUEUED/FAILED kèm queueId.
- Hợp nhất notification (16/12/2026): targeted `LifecycleAutomationTest` 7 +
  `SlaEmailNotificationSenderTest` 1 + `SmtpEmailSenderTest` 7 =
  15 run, 0 fail, 1 skipped (SMTP socket BLOCKED sandbox), BUILD SUCCESS.
- `SlaDashboardTest` 2: KPI/byDefinition/byScope/at-risk/recent breaches,
  endpoint tenant isolation + 403 khi thiếu `access-slas`.
- `SlaTimerPollerTest` 4: hai poller đồng thời claim/bắn đúng một lần,
  restart recovery từ dòng PENDING, bắn trùng idempotent (audit một lần),
  retry backoff rồi FAILED.
- `SlaTimerFlowableJobTest` 4 (DB H2 riêng, `sla.timer.mode=flowable-job`):
  async executor bật + handler `sla-timer` đăng ký, schedule tạo timer job
  thật và executor bắn (poller tắt), cancel xoá job + registry, migration
  backfill job cho dòng PENDING thời poller.
- Frontend: `npm ci`, `npx tsc --noEmit` PASS, `npx vitest run`
  **207/207 PASS** (gồm `slaDashboardLogic.test.ts` 2), `npm run build` PASS.
- Không khởi động dev stack; cổng 8080/5173/18080 sạch sau test. Chưa có
  browser screenshot cho dashboard (chưa chạy stack theo yêu cầu) — UI mới
  chứng minh bằng tsc/vitest/build, cần browser test khi tích hợp vào dev.

## Gộp org-directory vào dev (17/12/2026)
- Organization/routing directory: OrgUnit/Position/UserProfile/UserPosition/
  DelegateRule CRUD + UI Organization trong Design; SLA escalation target
  `assigneeManager/orgUnitManager/position/authority` (selection `orgRule`,
  email recipient `org:<rule>`) với fallback + audit
  ORG_ROUTING_FALLBACK/DELEGATED; approval authority limit, manager-chain,
  segregation of duties, delegate/substitute.
- Kiểm chứng bản gộp: mvn 290 run / 0 fail / 6 skipped (gate sandbox),
  vitest 225/225, tsc + build PASS, browser Chromium thật Organization +
  SLA dashboard KPI 0 pageerror (evidence 134/135, PNG local).
- Partial: chưa import CSV/LDAP/SCIM; approval check chưa enforce tự động
  tại complete task; Work chưa badge delegate/position.

## SLA bề mặt (18/12/2026)

### Done

- **Editor cấu trúc 6 tab + JSON phụ** trong Design (thay editor JSON
  thuần): Definition / Initialization / Assignment / Escalation /
  Completion / Suspension, tab JSON vẫn sửa/apply trực tiếp.
  **Provenance:** 5 tab Definition/Initialization/Assignment/
  Escalation/Completion + field khớp observed demo bundle/docs; tab
  **Suspension là PRD/own-decision** — demo probe chỉ render 5 tab,
  "Suspension" trên demo là i18n tồn dư, không tuyên bố demo parity
  cho tab này. Tab Escalation ẩn khi slaType không track escalation.
- **Preview due-date**: `POST /api/sla/definitions/{key}/preview`
  (definition chưa lưu trong body, `startAt` tùy chọn) trả
  reaction/completion due + calendar/timezone + problems (preview
  được definition chưa hoàn chỉnh, expression/holiday thiếu báo
  problem thay vì lỗi cứng); nút Preview trong tab Definition.
- **Work indicator**: task/case/process trong Work mang `sla`
  (status `onTrack/atRisk/breached/suspended/completed`,
  definitionKey/version, reaction/completion/dueAt,
  minutesRemaining, breached, timezone, suspendedAt/total). Chip
  icon+màu+thời gian còn/quá trên list card, khối SLA trong detail,
  filter theo status (gồm `none`) + sort theo SLA due cho cả Tasks
  lẫn Work items. **Provenance:** docs/own-decision — demo chưa quan
  sát được inbox nên không tuyên bố observed parity cho indicator.
- **SLA picker** (chọn definition key từ danh sách thật, thiếu quyền
  thì nhập tay) trong properties BPMN user task, CMMN human task và
  Lifecycle step; ghi `slaKey` compile thành `sla:reference`.
- **BPMN validate warning** khi `slaKey` không tồn tại; **delete
  definition ghi audit**.

### Partial / not-done còn lại

- Process/case-level SLA picker UI chưa có (picker mới ở task/step;
  `sla:reference` scope process/case vẫn viết qua XML/JSON).
- Tooltip chip chưa hiện chi tiết calendar (definition/status/due/
  suspended đã có).
- Audit definition (deploy/delete) chưa có API đọc.
- Flyway không đổi trong batch này (không bảng/cột mới).
- Header overdue tổng trong Work chưa có.

### Kiểm chứng

- Backend: test mới preview/indicator **8/8**, regression liên quan
  **69/69** (báo cáo batch; integration verify không sửa code sản
  phẩm nên không chạy lại toàn bộ).
- Frontend: vitest **420/420**, `vite build` OK, `tsc` còn 9 lỗi nền
  cũ (không thuộc batch).
- Browser Chromium thật (`docs/evidence-sla-surface/
  sla-surface-check.mjs`, seed qua API thật, báo cáo
  `bao-cao-test-browser.md` cùng thư mục): **ALL PASS 58 check,
  pageerror 0**, mobile 390 overflow 0. Gồm: editor 6 tab + JSON,
  sửa key/completion due 4h→8h/calendar preset standard→extended,
  preview hiện due, validate + deploy đối chiếu API, Work chip
  atRisk list + detail, filter atRisk/breached/all + sort SLA due
  (Tasks và Work items), BPMN SLA picker hiện
  `loanApplicationSLA`, dọn seed qua API. Screenshot 01–08 giữ local
  (snapshot push không nhận binary).
