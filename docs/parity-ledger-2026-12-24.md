# Parity ledger — Inspect/Hub + IDREF85 (2026-12-24)

Base: `main` `827c344` (repo `toannv6895/flowable-spike`).
Phạm vi giữ nguyên Design + Work + Inspect/Hub, không tự thu hẹp.
Tài liệu này chỉ ghi trạng thái/gap, không đổi code/module; tuân
`docs/architect-rules.md` (không thêm module, không chạm cửa `api`,
không đổi luật tầng).

## Provenance

- `[observed]`: quan sát trực tiếp (demo hoặc chạy test/code tại base).
- `[docs]`: tài liệu công khai Flowable Enterprise.
- `[inferred]`: suy ra từ code/docs, chưa chạy chứng minh.
- `[own-decision]`: lựa chọn của dự án, không phải parity đã quan sát.

Demo tenant chỉ có Design + Work: Hub 404, Inspect 403
`[observed]` (ghi trong `docs/archive/hub-status.md`,
`docs/inspect-status.md`). Vì vậy mọi đối chiếu Inspect/Hub dưới đây
là `[docs]`/`[own-decision]`, không mục nào là observed-demo.

Nguồn docs công khai đã đối chiếu 2026-12-24:

- https://documentation.flowable.com/latest/user/inspect.md
- https://documentation.flowable.com/latest/user/hub/introduction.md
- https://documentation.flowable.com/latest/develop/rest-api/inspect/index.html

## 1. Ledger 215

| Trạng thái | Số |
|---|---:|
| Closed | 181 |
| Carry-over | 33 |
| Rejected | 1 |
| Tổng | 215 |

- Số trên là trạng thái ledger đã báo cáo 2026-12-22 (181/33/1,
  0 fixed/retest chờ) `[inferred — từ hồ sơ đội test]`.
- Kiểm tra tại base `827c344`: repo không chứa file ledger finding
  (tìm `*ledger*` chỉ ra SLA effect ledger; grep `IDREF85` trong
  `docs/` không có hàng ledger) `[observed]`. Do đó đợt này
  **không** tái kiểm đếm 215 từ repo được; số 215 giữ nguyên trạng
  thái đã báo cáo, chưa phải số đã audit lại.
- Major còn mở duy nhất theo ledger: IDREF85, carry-over ngoài
  scope §19 (xem mục 2). Carry-over còn lại là minor.
- Hệ quả: muốn ledger thành nguồn sự thật trong repo cần quyết
  định đưa file ledger + script validate vào repo (mục 5).

## 2. IDREF85

### Đã xác minh `[observed]`

- Regression test còn tồn tại tại base `827c344`:
  `app/src/test/java/com/example/spike/engineshared/application/ModelReferenceRootFixIdref848586Test.java`
  (6 `@Test`, gồm `startTriggersInSentryStrippedGuardKept`).
- Fix còn trong code:
  `modules/core/engineshared/.../DefinitionsNormalization.java`
  (MRR-361 / IDREF85): `planItemStartTrigger` /
  `caseFileItemStartTrigger` nằm trong `sentry` bị strip khi
  compile (trước đây validate sạch rồi deploy 422 XSD);
  `planItemOnPart` hợp lệ được giữ.
- Chạy targeted trên cây riêng `~/work/parity-idref` tại đúng
  `827c344`, không restart stack chung:
  `mvn -pl app -am -Dtest=com.example.spike.engineshared.application.ModelReferenceRootFixIdref848586Test -Dsurefire.failIfNoSpecifiedTests=false test`
  → **BUILD SUCCESS, Tests run: 6, Failures: 0, Errors: 0,
  Skipped: 0**.
- Lưu ý chạy: `-o` (offline) FAIL vì local repo thiếu
  `spring-boot-starter-opentelemetry`/`micrometer-registry-prometheus`;
  chạy online `-am` PASS. Đây là thiếu artifact cache, không phải
  test đỏ.

### Kết luận carry-over §19

- Nhãn ledger "carry-over ngoài scope §19" **còn đúng về sổ**:
  IDREF84/86 đã đóng đủ phiếu retest làn bảo đảm, IDREF85 được giữ
  carry-over theo cổng scope §19 (XML chế tác ngoại lai ngoài
  scope chỉ cần từ chối rõ ràng/nhất quán), chưa có phiếu retest
  bảo đảm đóng IDREF85.
- Nhãn đó **không còn đúng nếu hiểu là "chưa có fix/test"**: fix
  strip + regression test vĩnh viễn đã có và xanh tại base.
- Không tự đóng ledger trong đợt này: đóng cần (a) quyết định
  scope — variant sentry startTrigger có vào scope không, và
  (b) retest làn bảo đảm ≥2/3 theo protocol. Thiếu hai điều đó,
  giữ carry-over là đúng quy trình, không phải nợ kỹ thuật chưa sửa.

## 3. Inspect — gap

Đã có (theo `docs/inspect-status.md` +
`docs/evidence-inspect/bao-cao-test-browser.md`, đối chiếu code
`modules/surface/inspect` tại base) `[docs]` + `[own-decision]`:

- List/detail instance case+process (running + historic),
  execution tree, diagram highlight current/completed/pending
  (fit-to-view, zoom/pan/minimap, connector BPMN/CMMN),
  variables sửa/xoá inline, evaluate biểu thức tập an toàn,
  trigger timer/signal/message/waiting-event, exceptions
  dead-letter + stacktrace, details/identity links, timeline.
- Breakpoint theo activity + pause/resume/step-job/
  retry-deadletter; test run từ definition; test set
  expected/actual; gate `access-inspect|access-design|admin`,
  không system bypass, audit `INSPECT`, locale VI/EN.
- Evidence browser: Chromium thật, pageerror 0, mobile 390
  overflow 0 (evidence cũ 2026-12-19, chưa retest tại base này).

Thiếu — thi công được (không cần quyết định phạm vi mới):

| Gap | Provenance | Ghi chú |
|---|---|---|
| Record test từ thao tác Work (complete task/manual activation tự ghi thành test model, Current Test tab) | [docs] | Lõi Inspect Enterprise; hiện chỉ test run/test set có sẵn |
| Skip/mock service task (skip definition + mock output) | [docs] | Cần cơ chế skip trong engine OSS, kiểm chứng spike trước |
| Breakpoint before/after riêng + step từng activity/fast-forward tới breakpoint | [docs] | Hiện breakpoint 1 điểm/activity, chỉ async/wait |
| Bulk runs + Available Tests export/import JSON + publish test từ Design | [docs] | 2026.1; test set hiện chạy từng bộ |
| Form debugger (Current form: sửa payload/definition, evaluate trên form) | [docs] | Chưa có |
| Test Users / impersonate khi test | [docs] | Chưa có |
| Event channels tab, Definitions tab đầy đủ, decision/form preview từ diagram | [docs] | Partial/chưa có |
| Biến local scope từng execution/plan item; context activities/REST executions/event registry/identity links đầy đủ | [docs] | Hiện biến instance scope |
| Evaluate đầy đủ (bean/method) | [docs] | Hiện tập an toàn chặn method/bean — nới cần review bảo mật |
| Agent instances trong Inspect (timeline/token/cost) | [docs] | Gắn AI Agent — xem mục cần quyết định |

Thiếu — cần quyết định:

- Breakpoint dừng synchronous execution: OSS engine không có hook
  `[observed — giới hạn engine ghi trong inspect-status]`. Muốn
  parity đầy đủ phải quyết: chấp nhận giới hạn async/wait
  (own-decision ghi rõ) hay đầu tư cơ chế chặn execution riêng.
- CMMN pause/resume + signal/message CMMN: engine không hỗ trợ
  như BPMN (422 hiện tại) `[observed]`. Quyết giữ 422 rõ ràng hay
  mô phỏng ở tầng trên.
- Vị trí Inspect: Enterprise mở panel dock trong Work từ user menu
  `[docs]`; dự án đặt khu vực Inspect riêng ở topbar
  `[own-decision]`. Giữ own-decision hay đổi theo docs.
- Bật/tắt Inspect kiểu `flowable.inspect.enabled` + cảnh báo
  không dùng production `[docs]`: dự án gate theo quyền
  `[own-decision]`; cần quyết có thêm cờ tắt toàn cục cho prod.
- Agent instances/mock service registry trong Inspect: phụ thuộc
  quyết định AI Agent/MCP (đang không giao xây) — không tự mở.

## 4. Hub — gap

Đã có (theo `docs/archive/hub-status.md` +
`docs/evidence-hub-phase1/bao-cao-test-browser.md`, đối chiếu code
`modules/surface/hub` + `frontend/src/components/hub` tại base;
hub-status viết 2026-12-18 nên một số mục "phase 2" đã land sau
đó và được ghi đính chính ở đây) `[docs]` + `[own-decision]`:

- Instances case/process/task: list/filter/detail
  variables/tasks/jobs/content, suspend/activate/terminate/delete
  + reason + audit, sửa biến có version token, bulk action,
  migration validate/run/bulk (thu hẹp: cùng key, không historic).
- Jobs executable/timer/suspended/dead-letter/history:
  execute/retry/move/reschedule/retries/delete + bulk;
  Deployments/definitions: list/detail/XML/suspend/activate/delete
  có guard cascade.
- Content items: duyệt/preview/versions/renditions/download/xoá
  có audit (xoá là vượt docs `[own-decision]`).
- Indexes: status/rebuild đồng bộ có claim/purge; Identity
  read-only; Audit lọc category/action; app-logs.
- Housekeeping: config/preview/run async + stop/monitor
  (partial: chưa filter business key/start-finish riêng,
  chưa compute/delete parts như docs).
- Secrets tenant write-only + OAuth client quản trị + UI
  Security (OAuth/Bí mật) — đã land sau hub-status, có endpoint
  `HubOAuthClientController`/`HubSecretController` tại base
  `[observed — code]`. Carry-over: nối secret resolver vào caller
  Service Registry/Event.
- Permission mịn `hub:<area>:<type>:<action>`, không system bypass
  identity rỗng, tenant khác 404, audit `HUB` SUCCESS+FAILURE.
- Evidence browser: 35 check PASS, pageerror 0, mobile 390
  overflow 0 (evidence 2026-12-18, chưa retest tại base này).

Thiếu — thi công được:

| Gap | Provenance | Ghi chú |
|---|---|---|
| Tenant Variables (cấu hình key/value theo tenant) | [docs] | Chưa có endpoint/UI Hub |
| Decisions (DMN decision instances/audit trong Hub) | [docs] | Chưa có surface Hub riêng |
| Master Data trong Hub | [docs] | Module masterdata có, Hub chưa có panel |
| Form Instances / Action Instances / Sequence Values / SLA Audit instances | [docs] | Chưa có panel Hub (SLA audit có ở nơi khác) |
| Incidents riêng (producer incident, không chỉ dead-letter + lọc exception) | [docs] | Hiện partial, ghi rõ không fake row |
| Batches (batch job monitor) | [docs] | Chưa có |
| System Info + Health Dashboard/Dashboards Hub | [docs] | Overview có counts, chưa phải health dashboard |
| Apps/Definitions drill-down + global search (Cmd-K) | [docs] | Hiện list phẳng theo section |
| Async rebuild index + content reindex riêng | [docs]/[inferred] | Hiện rebuild đồng bộ, content search DB query |
| UI quản trị role/permission Hub Configuration | [docs] | Hiện gán qua identity groups |
| Historic/cross-key migration, pre/post script, async batch migration | [docs] | Ngoài phạm vi migration thu hẹp hiện tại |

Thiếu — cần quyết định:

- Hub Configuration đầy đủ: clusters/environments (Hub nối nhiều
  runtime), Hub users/groups/roles/permissions riêng, license
  `[docs]`. Dự án hiện một runtime, identity dùng chung
  `[own-decision]`. Đây là quyết định kiến trúc/triển khai, không
  phải việc thi công thường.
- Agent Instances + Agent Connections + Agent Model Prices
  `[docs]`: phụ thuộc quyết định AI Agent/MCP, không tự mở.
- IDM ghi trong Hub (tạo/sửa user/group) `[docs]`: hiện read-only
  `[own-decision]`; mở ghi cần quyết ranh giới với Identity/IdP
  (IdP sở hữu login/MFA/groups theo thiết kế identity hiện tại).
- Audit Hub mặc định tắt ở Enterprise `[docs]`, dự án bật sẵn
  local `[own-decision]` — giữ hay đổi theo docs khi lên prod.

## 5. Quyết định cần người dùng

1. Ledger 215: đưa file ledger + validate script vào repo làm
   nguồn sự thật, hay giữ hồ sơ ngoài repo và chấp nhận không
   tái kiểm đếm được từ code?
2. IDREF85: variant sentry startTrigger vào scope để retest bảo
   đảm đóng ledger, hay giữ carry-over ngoài scope §19 vĩnh viễn
   (fix/test đã xanh, chỉ còn nhãn sổ)?
3. Inspect: chấp nhận giới hạn breakpoint async/wait + CMMN
   422 như own-decision chính thức, hay đầu tư cơ chế riêng?
   Ưu tiên thi công tiếp: record test từ Work, skip/mock, hay
   bulk/export-import?
4. Hub phase tiếp: ưu tiên Tenant Variables/Decisions/Master
   Data/Form-Action-Sequence-SLA panels, hay Hub Configuration
   (clusters/roles) trước? IDM trong Hub giữ read-only?
5. Agent surfaces trong Inspect/Hub: giữ đóng theo quyết định
   AI Agent/MCP hiện tại, xác nhận không mở trong parity đợt này.
6. Retest evidence Inspect/Hub tại base mới (evidence hiện từ
   2026-12-18/19): giao retest browser thật trước khi tuyên bố
   parity, hay chấp nhận evidence cũ + targeted test?
