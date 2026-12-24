# Inspect nguyên khối — status

Ngày: 2026-12-19. Chương trình Olivia duyệt 2026-12-19. Clean-room:
khái niệm theo docs công khai Flowable Inspect [docs], không sao
chép code/text/asset proprietary.

## Provenance / demo

- Demo probe 2026-12-19 bằng cookie Olivia cấp (standing rule):
  `GET /work/inspect-api/current-user|test-instances|inflight-test-models`
  đều **403** [observed]; `/work/platform-api/work-definitions` 200
  (cookie sống), Design workspaces 200. Inspect/test-set run thật
  trên demo **không chạy được** (403) — không tạo dữ liệu test nào
  trên demo, residue: không có. Cookie không ghi/hiển thị.
- Chuẩn tính năng: Flowable Inspect User Guide + Inspect REST API
  docs (execution tree, variables, trigger timer/signal/message,
  breakpoint, test model expected/actual) [docs].
- Gate `access-inspect|access-design|admin`, không system bypass
  [own-decision, như Hub]. Khu vực Inspect riêng ở topbar
  (Design | Work | Hub | Inspect) [own-decision; Enterprise mở
  Inspect từ Work user menu — docs].

## Đã làm (done)

### Backend `inspect` module + Flyway V13
- `GET /api/inspect/instances?type=&q=` case+process running +
  historic, tenant-scoped (default tenant khớp cả blank BPMN lẫn
  literal `default` CMMN), tenant khác 404, thiếu quyền 403
  (kể cả identity rỗng).
- `GET /api/inspect/instances/{type}/{id}`: execution tree
  (BPMN executions / CMMN plan item instances), diagram elements
  từ model thật + DI (state current/completed/pending, stage
  CMMN highlight), variables, jobs (executable/timer/suspended/
  deadletter), timeline (historic activity/plan item + audit
  INSPECT), breakpoints + hit.
- `POST .../variables` sửa biến thật, audit category `INSPECT`
  action `variable.set` kèm before/after; biến tên nhạy cảm
  (token/secret/password...) luôn `[redacted]` trong audit
  (adversarial-1). Tên biến phải addressable trong evaluate
  (chữ cái đầu, chữ/số/_/$, ≤100 ký tự) else 400
  (adversarial-5). Evaluate nạp giá trị đầy đủ, chỉ kết quả hiển
  thị bị cắt kèm `truncated/originalLength` (runtime-1).
- `POST .../trigger` kind `timer|signal|message|trigger`:
  timer move+execute job thật; signal/message BPMN correlate
  execution thật (CMMN 422 unsupported, không fake); trigger =
  BPMN wait-state trigger / CMMN manual activation plan item
  enabled. Thiếu timer 409, kind lạ 400.
- Breakpoint/step: `POST/DELETE .../breakpoints[/{activityId}]`
  lưu definition (V13 `inspect_breakpoint`), hit khi activity
  đang current; tạo breakpoint trên activity current của process
  thì pause (suspend) thật. `POST .../step` action
  `pause|resume|step-job|retry-deadletter`: step-job execute đúng
  1 async job (không bao giờ bắn timer — timer qua trigger có xác
  nhận theo tên, wave1b adversarial-2); retry-deadletter move
  dead-letter job về executable với 3 retries (Hub Jobs Move
  [docs], runtime-5). Async executor luôn bật: timer/async tự
  chạy, job lỗi hết retry vào dead-letter (runtime-2); hành động
  ghi thất bại cũng có audit FAILURE (adversarial-8).
- Test run: `GET /api/inspect/definitions` (Design bpmn/cmmn
  latest), `POST /api/inspect/test-runs` start instance thật gắn
  marker `_inspectTestRun`, `DELETE .../instances/{type}/{id}`
  chỉ xoá được test-run instance (cleanup, audit).
- Test set: `GET /api/inspect/test-models`,
  `POST /api/inspect/test-models/{key}/run` nối test-set type đã
  có (`TestModelRuntimeService`), expected/actual từng assertion,
  instance test tự cleanup như cũ.
- Locale VI/EN đủ key `inspect.*` + `common.inspect` (i18n test
  chặn thiếu key), UI ít chữ icon+nhãn ngắn, không UUID ở bề mặt
  chính (tên/status/businessKey).

### Frontend `components/inspect/`
- Shell: list instance + search, Test run (model + nút chạy),
  Test set (nút chạy, bảng Kỳ vọng/Thực tế ✓/✗), detail: action
  pause/resume/step job/timer/signal/message/trigger/xoá test
  run, diagram SVG highlight current (click node = toggle
  breakpoint, chấm đỏ), execution tree + jobs, variables sửa
  inline (Enter lưu), timeline.
- Mặc định identity olivia có thêm `access-inspect`.

## Partial / giới hạn OSS (ghi thẳng)

- **Breakpoint không dừng được synchronous execution**: OSS engine
  không có breakpoint hook. Breakpoint chỉ có tác dụng tại async
  job/wait state (pause process khi activity đang current +
  step-job từng job). Service task đồng bộ chạy qua không dừng
  giữa chừng được — không fake.
- **CMMN pause/resume 422**: engine không suspend được case
  (như Hub). Step-job/timer/trigger plan item vẫn chạy thật.
- Signal/message trigger CMMN 422 (BPMN-only trong OSS API dùng).
- Diagram là SVG hộp theo DI/lưới fallback, không phải canvas
  bpmn-js/cmmn đầy đủ; không vẽ sequence flow/sentry.
- Chưa có: record test từ thao tác Work (Enterprise ghi action
  thành test model), skip/mock service task, expression evaluate
  trong scope, test user definitions, inflight test model
  publish/bulk run. Test-set authoring vẫn ở Design editor cũ.
- Variables scope: chỉ biến instance (không local scope từng
  execution/plan item).

## Verify

- Backend: `InspectBackendTest` 2 test (gate 403 + identity rỗng,
  tenant 404, test run process/case, diagram current, variable
  edit + audit timeline, breakpoint hit + suspend/resume, trigger
  400/409, CMMN pause 422, test-set expected/actual passed,
  cleanup delete) + `HubBackendTest` regression: **5/5 PASS**.
- Frontend: vitest **466/466 PASS** (gồm inspect logic 5 test),
  `tsc --noEmit` sạch.
- Browser Chromium thật (backend jar 18081 + Vite 15173, tắt stack
  sau test): **7/7 check PASS, pageerror 0**, mobile 390 overflow
  0. Ảnh `docs/evidence-inspect/`:
  - `01-inspect-shell.png` — tab Inspect, list instance/test
    run/test set.
  - `02-test-set-expected-actual.png` — Loan Decision Test
    passed 2✓, Kỳ vọng/Thực tế APPROVE + MANUAL_REVIEW.
  - `03-case-detail-diagram-tree-variables.png` — Loan Case test
    run: diagram highlight Review + Additional checks (current),
    execution tree, biến.
  - `04-timeline.png` — timeline sự kiện.
  - `05-breakpoint-hit.png` — chấm breakpoint trên node current.
  - `06-mobile-390.png` — mobile không tràn ngang.
  - PNG giữ local (snapshot push không nhận binary như các batch
    trước); `bao-cao-test-browser.md` đi kèm.
- Không redeploy AWS.

## QA evidence 19/12 chiều — đã sửa

- Auto-select phiên đầu khi vào (và sau khi xoá phiên đang xem).
- Diagram vẽ connector thật: BPMN sequence flow; CMMN stage là khung
  chứa step, sentry là kim cương trên connector entry/exit (dashed
  vàng) + legend Giai đoạn/Bước/Điều kiện vào-ra/Đang chạy. Backend
  trả `connectors[]`, element `kind/parentId`, `currentActivityNames`.
- i18n VI/EN toàn bộ nhãn Inspect (Phiên chạy/Chạy thử/Bộ kiểm
  thử/Sơ đồ/Cây thực thi/Tín hiệu/Thông điệp/Kích hoạt/Chạy 1 việc/
  Hẹn giờ + trạng thái), kể cả nhãn Hub liên quan; evidence EN riêng.
- Ẩn biến hệ thống `_inspectTestRun` (backend lọc tiền tố `_`),
  hiện tên hiển thị thay raw id ở header/tree/timeline.
- Kết quả bộ kiểm thử tách tab riêng khỏi chi tiết phiên.
- Mobile 390: topbar nav vừa đủ 4 tab (Inspect không cắt), overflow 0.
- Evidence chụp lại sạch 01–07 (`inspect-check.mjs`, assert trong
  script), pageerror 0. Partial giữ nguyên: breakpoint synchronous,
  CMMN pause 422, signal/message CMMN 422 như trên.

## Batch 19/12 tối — layout diagram + context panel + bổ sung

Provenance: layout/tab ngữ cảnh theo mô tả Enterprise Inspect
[docs, demo 403]; chi tiết triển khai [own-decision]. Không push,
không redeploy AWS trong batch này.

### Layout (sửa nhận xét diagram lệch trái, phải trống)
- Detail là lưới `diagram | panel ngữ cảnh phải 400px` dùng hết
  chiều ngang; diagram trong viewport chiều cao cố định 540px,
  SVG `preserveAspectRatio="xMidYMid meet"` căn giữa fit-to-view,
  zoom +/− (40–400%, hiện %), nút Vừa khung, pan kéo nền,
  phóng to toàn màn hình/thu nhỏ, minimap góc dưới-phải (click để
  nhảy tâm). Mobile ≤860px xếp dọc, viewport 380px, overflow 0.
- Panel phải tab: Biến / Cây thực thi / Việc & sự kiện (kèm đếm
  chờ) / Dòng thời gian / Chi tiết. Click node mở menu nhỏ tại
  điểm click: thêm/bỏ breakpoint, Kích hoạt nếu node đang current.
- Header detail gọn còn pause/resume/step-job/xoá test-run;
  timer/signal/message chuyển vào tab Việc & sự kiện.

### Backend + UI bổ sung
- `POST .../evaluate`: EL qua engine ExpressionManager trong scope
  biến instance, tập an toàn (biến/literal/toán tử/truy cập
  map-list; chặn gọi method/bean, gán, `.class`, `execution`),
  container read-only + giá trị JSON-safe, lỗi 400 sạch, audit
  `expression.evaluate` (thành công/thất bại). UI ô biểu thức +
  kết quả kèm type ở tab Biến.
- `DELETE .../variables/{name}` xoá biến thật (404 nếu không có,
  chặn biến hệ thống `_`), audit `variable.delete`; biến hiện
  type chip + scope `instance`/`phiên`.
- Detail thêm `waitingEvents[]` dữ liệu engine thật: timer job
  (jobId/dueDate), BPMN signal/message event subscription
  (name/executionId), CMMN signal/user/generic event listener;
  mỗi dòng nút Kích hoạt riêng (timer theo jobId, signal/message
  theo execution, user/generic listener complete thật, CMMN
  signal trigger plan item listener — engine từ chối thì 409
  sạch, không fake). Jobs hiện kind executable/suspended/
  deadletter.
- `exceptions[]`: dead-letter job kèm exception + stacktrace thật
  (cap 8000 ký tự), UI thu gọn `<details>`.
- `details{}`: definition name/key/version, người bắt đầu,
  identity links, trạng thái, businessKey, thời gian; instance id
  chỉ trong mục thu gọn Mã kỹ thuật.
- Locale VI/EN đủ key mới; auto-select giữ nguyên.

### Partial còn lại
- Breakpoint synchronous / CMMN pause 422 / message CMMN 422 như
  cũ. Evaluate là tập an toàn, không gọi bean/method như
  Enterprise đầy đủ. Chưa record test từ Work, skip/mock service
  task, bulk run, form debugger, test users, breakpoint
  before/after riêng, biến local scope từng execution.

### Verify batch này
- Backend `InspectBackendTest`+`GovernanceTest`: **6/6 PASS**
  (thêm evaluate true/bare/method-chặn/EL-hỏng 400, xoá biến +
  audit + 404, details/waiting/exceptions/type/scope).
  `mvn test-compile` sạch.
- Vitest **474/474** (51 file, +1 test viewBox/zoom),
  `tsc --noEmit` sạch, `npm run build` OK.
- Chromium thật + backend thật (18081/15173, DB tươi, tắt stack
  sau test, port sạch): `inspect-check.mjs` assert lưới
  diagram-trái/context-phải cùng hàng, viewport ≥500px,
  preserveAspectRatio meet, zoom 130%, menu node, evaluate true,
  tab waiting/details/timeline, mobile overflow 0, EN đủ nhãn;
  **pageerror 0**. Ảnh `docs/evidence-inspect/` 01–09 (xem
  `bao-cao-test-browser.md` từng ảnh).


## Lát ih-inspect 2026-12-24 — recording/breakpoint/skip/bulk/form debugger

Base `a650c2c`, branch `ih-inspect-20261224`, hợp đồng architect
đóng băng §2 + ADR-0007. Demo Inspect 403 [observed]; tính năng
[docs], chi tiết hợp đồng [own-decision]. Không mục nào
observed-demo. Backend only; UI là lát ih-ui riêng.

### Done

- **Recording test / Current Test** [docs]: `POST/GET/DELETE
  /api/inspect/recordings[/{id}]`, `POST /{id}/finish`,
  `POST /{id}/actions`. Start test-run instance hoặc attach
  instance test-run đang chạy; verb ghi Inspect
  (variables/trigger/step/skip) tự append step; action
  `completeTask`/`manualActivation` thực hiện trên engine thật
  rồi ghi step. Finish materialise test model qua
  `testmodel.api.TestModels.save` (key trùng 409, không ghi đè
  lặng), replay action mới `manualActivation|skipActivity|
  trigger|deleteVariable` trên engine thật, assertion state +
  biến cuối không nhạy cảm. V50 `inspect_recording` (integrator renumber V47->V50: main đã có V47 comment/V48 oauth/V49 governance) steps jsonb.
- **Breakpoint before/after + fast-forward** [docs concept,
  own-decision semantics]: `position` mặc định `before` = hành vi
  cũ; `after` hit khi activity vừa hoàn thành trên verb dời
  execution, response ghi giới hạn synchronous. `step
  action=fast-forward` execute async job từng cái tới breakpoint
  hit / instance kết thúc / trần 50, không bao giờ bắn timer,
  trả `{executed,stoppedReason,cap}`; process đang pause được
  re-pause. `executed` đếm job chính verb execute (async executor
  luôn bật có thể chạy job trước).
- **Skip/mock service task** [docs]: `POST
  .../skip-activity {activityId,mockVariables,reason}` BPMN
  service task đang current, đúng một outgoing flow vô điều
  kiện; set mock rồi move execution bằng change-state API thật,
  audit `activity.skip` + reason + tên biến mock. CMMN / không
  current / flow mơ hồ / engine từ chối = 422, execution không
  di chuyển, mock rollback.
- **Bulk/export/import test model** [own-decision]:
  `POST /test-models/bulk-run` trần 20 key, lỗi từng mục riêng;
  `GET /test-models/{key}/export` `schemaVersion:1`, không mang
  tenant/id gốc; `POST /test-models/import` validate
  schema/256KB/200 assertion, trùng key + overwrite=false 409,
  không chạy test khi import.
- **Local variables + event subscriptions** [own-decision]:
  `GET .../variables?scope=instance|local&executionId=`, POST
  variables thêm `scope,executionId` (mặc định instance = cũ);
  local chỉ BPMN execution thuộc instance, execution lạ/tenant
  khác 404, ghi local không rò instance scope (detail instance
  scope = biến root execution). `GET .../event-subscriptions`
  signal/message/timer/CMMN listener thật, instance kết thúc
  list rỗng.
- **Form debugger** [own-decision, ADR-0007]: `POST
  .../form-debug {taskId?,payload,expression?,apply}` dry-run
  diff + evaluate trong scope payload đã merge không persist
  (read gate); `apply=true` ghi biến qua write-gate + audit +
  recording. Biến nhạy cảm mask + ngoài evaluate scope.
- Gate giữ nguyên: đọc access-inspect/design/admin, ghi
  access-inspect/admin + `spike.inspect.write-enabled`; identity
  rỗng 403, tenant khác 404, audit INSPECT SUCCESS+FAILURE cho
  verb ghi mới. Không module/cạnh surface mới; baseline đo lại
  trong ADR-0007.

### Partial / giới hạn ghi thẳng

- **Record trực tiếp từ Work UI: partial.** Cần cạnh
  `work<->inspect` = đổi luật + ADR riêng (ADR-0007). Complete
  task/manual activation qua recording actions verb thì ghi +
  replay được; thao tác làm trong Work không tự vào recording.
- **Form schema validation: partial.** Inspect không phải
  consumer `form.api` (PORT_CONSUMERS); response
  `validationAvailable:false`, chỉ kiểm tên biến + diff/evaluate.
- Breakpoint synchronous vẫn không dừng được (OSS không hook);
  CMMN pause/signal/message giữ nguyên giới hạn cũ. Evaluate giữ
  tập an toàn, không bean/method.
- Biến nhạy cảm actor tự nhập trong recording được lưu để replay
  (mask mọi bề mặt đọc/audit); test model export có thể chứa
  giá trị đó — dùng `secret://` cho credential thật (ADR-0007).

### Verify

- `InspectParity20261224Test` 5/5: recording completeTask +
  manualActivation materialise/replay passed, sensitive mask,
  finish-twice/duplicate 409, cancel cleanup; skip/mock thật +
  guard 400/403/404/422; breakpoint after hit + pause,
  fast-forward chain + timer không bị bắn + event
  subscriptions; local variables hai scope + foreign execution
  404; form debugger dry-run/apply + designer apply 403;
  bulk/export/import trần + per-item error + cross-tenant 404;
  persona rỗng/work/designer theo qa-matrix.
- Regression Inspect cũ + mới: 20/20 PASS
  (InspectBackend/DevRound1/DevRound2/Wave1/Wave1b/Parity).
- `tools/arch/arch-gate` PASS (ratchet + dependency + index).
- Migration (lát V47, integrator renumber V50) trên PostgreSQL 17 cô lập: DB trống chạy
  V1→V47 (số gốc của lát) không lỗi, schema recording jsonb + breakpoint position
  default `before`, before+after cùng activity insert được;
  container xoá sau test. Stack chung 8080/5173 không restart.
