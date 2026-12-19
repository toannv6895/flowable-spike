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
  action `variable.set` kèm before/after (redact credential như
  audit chung).
- `POST .../trigger` kind `timer|signal|message|trigger`:
  timer move+execute job thật; signal/message BPMN correlate
  execution thật (CMMN 422 unsupported, không fake); trigger =
  BPMN wait-state trigger / CMMN manual activation plan item
  enabled. Thiếu timer 409, kind lạ 400.
- Breakpoint/step: `POST/DELETE .../breakpoints[/{activityId}]`
  lưu definition (V13 `inspect_breakpoint`), hit khi activity
  đang current; tạo breakpoint trên activity current của process
  thì pause (suspend) thật. `POST .../step` action
  `pause|resume|step-job`: step-job execute đúng 1 async/timer
  job rồi re-pause nếu đang suspended.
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
