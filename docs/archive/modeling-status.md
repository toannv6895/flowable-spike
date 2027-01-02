# DMN + BPMN editor đợt đầu — 2026-12-16

Branch `dev`. Canvas chốt **diagram-js** (MIT, không watermark; không dùng
bpmn-js/dmn-js/cmmn-js) + bpmn-moddle cho XML, theo spike
`spike-bpmn-cmmn-dmn` (`docs/canvas-spike.md` ở branch spike).

## Đã làm

- Backend module `modeling` (`/api/modeling/definitions`): definition
  bpmn/dmn versioned + tenant isolation, validate tự viết (DMN hit policy/
  cột/expression; BPMN start/end/edge/boundary), deploy/start BPMN và
  deploy/evaluate DMN trên Flowable OSS 8.0.0 thật.
- Seed tenant default: DMN `loanDecision` (FIRST, salary/riskTier →
  approved/decision), BPMN `loanApproval` (user task form/SLA reference,
  gateway, service task, boundary timer PT4H). Design registry thêm hai
  model này; `customerOnboarding`/`riskDecision` cũ giữ nguyên.
- DMN editor antd trong Design shell: decision table sửa inline, hit policy
  7 loại + aggregation COLLECT, thêm/xóa input/output/rule, validate/
  deploy/evaluate/export/import XML, panel variables JSON.
- BPMN editor diagram-js: palette nhóm Events/Tasks/Gateways, kéo-thả/click
  thêm, kéo nối, properties panel phải tooltip `?` (assignee/formKey/
  slaKey/service/event/data reference, condition, timer/error), undo/redo,
  zoom, validate/deploy/start/export/import XML. Graph JSON là schema của
  mình, XML sinh qua bpmn-moddle kèm DI + extension `sr:reference`.
- Tab/breadcrumb/Ctrl+K/Overview dùng chung; tạo model bpmn/dmn kèm
  definition tối thiểu.

## Kiểm chứng

- mvn 183 run / 180 pass / 3 skipped (broker gate như trước), gồm
  `ModelingHttpTest` 6 test deploy/start/evaluate thật.
- vitest 95/95, tsc sạch, build pass (chunk lazy BpmnEditor ~125 kB).
- Browser Chromium thật + backend/Vite: 8 PASS / 0 FAIL, 0 pageerror —
  DMN table + evaluate salary 6000/low → APPROVE, BPMN canvas 14 element
  + deploy + start instance. Evidence `docs/evidence-design/42..45`
  (PNG local, snapshot không push binary). Stack đã dừng, port sạch.
- Browser bắt được 2 lỗi unit test không thấy: attr `label` đụng setter
  diagram-js làm crash canvas (đổi sang `name`), validator chưa nhận
  `props.hostId` của boundary.

## Partial / chưa parity

- BPMN mới 8 node type; chưa subprocess/pool/lane/message event/script
  task/DMN task/document task, chưa token simulation, DI waypoint thẳng.
- DMN một decision table; chưa DRD/decision service, import XML là parser
  cho một bảng, output chuỗi tự viết ngoặc kép.
- CMMN vẫn placeholder. Chưa app package deploy Design→Work, chưa lock/
  revision diff/save-all, chưa permission gate riêng cho modeling (chỉ
  tenant isolation), identity vẫn stand-in chờ OIDC.

## BPMN mở rộng subprocess/pool/message/DMN/simulation (2026-12-16)

- Palette thêm Containers (subProcess/pool/lane) và message start/catch/
  boundary, script task, DMN task, call activity. Kéo node vào/ra
  container đổi `parentId` theo hình học; container resize được;
  subprocess expanded/collapsed (collapsed ẩn node con, XML giữ nguyên).
- Pool/lane: XML sinh collaboration + participant + laneSet/flowNodeRef;
  nối xuyên pool thành message flow nét đứt, trong pool là sequence flow.
- DMN task là `serviceTask flowable:type="dmn"` + field extension
  `decisionTableReferenceKey` (businessRuleTask là Drools/kie, không dùng);
  properties decision key/mapping/result variable. Script task
  scriptFormat + script, call activity calledElement, message name.
- Token simulation trong editor: step/play-pause/reset, highlight
  node/edge, execution log, exclusive gateway theo condition biến hoặc
  chờ user chọn path, parallel fork/join, vào/ra subprocess, message
  flow gửi song song. Boundary không tự kích hoạt trong simulation.
- Validator backend mở rộng: parent unknown, subprocess thiếu start/end
  trong, DMN/call/script/message thiếu cấu hình, message flow cùng pool.
- Kiểm chứng: mvn 185 run / 182 pass / 3 skipped (broker gate), gồm
  deploy/start thật graph subprocess+lane+script+DMN+call+message catch;
  vitest 100/100, tsc sạch, build pass; browser Chromium thật PASS
  subprocess/pool/lane canvas, simulation 9 step tới Done, deploy +
  start instance, 0 pageerror. Evidence `docs/evidence-design/46..48`
  (PNG local). Stack đã dừng, port sạch.
- Partial: DI waypoint thẳng (message flow chéo dài), pool phụ là
  process không executable, chưa event subprocess/transaction/multi-
  instance, chưa association/annotation/data object trên canvas, DMN
  mapping mới lưu sr:reference chưa áp runtime, simulation chưa chạy
  script/DMN thật và boundary không tự kích hoạt.

## BPMN UI bổ sung palette/canvas/properties (2026-12-16)

Đối chiếu Flowable editor: trước đợt này thiếu palette phụ, context pad
append/duplicate, align/distribute, auto-layout, minimap, search element,
validation click nhảy node, revision diff, data contract/where-used và
properties sâu. Đã bổ sung:

- Palette 30 type: thêm timer start/catch, boundary compensation,
  error/terminate/compensate end, send/receive/manual task,
  inclusive/event gateway, data object, text annotation; association
  edge nối annotation/data object. XML round-trip giữ các type mới.
- Context pad: connect, append user task/gateway/end nối tiếp,
  duplicate, delete. Toolbar icon: lasso chọn nhiều, align
  left/center/right/middle, distribute ngang, auto-layout theo rank
  sequence flow, search element theo label/id/type/props click nhảy
  node, minimap SVG click chọn node, zoom fit/in/out giữ nguyên.
- Validation panel: problem client kèm nodeId, click nhảy tới node;
  backend validator thêm priority/multi-instance/data-object warnings.
- Revision diff gọn so với bản đã lưu (add/remove/change node/flow,
  click nhảy node), data contract cấp process
  (`name:type*` mỗi dòng, lưu graph + sr:reference trong XML),
  where-used form/sla/service/event/data/decision/process click nhảy.
- Properties: candidate users/groups, due date, priority, category,
  listeners (task/execution), documentation, multi-instance
  parallel/sequential + collection/element/completion, data object
  variable/state, annotation text, subprocess event/transaction/
  compensation flags (XML triggeredByEvent/Transaction/
  isForCompensation).

Kiểm chứng: mvn 185 run / 182 pass / 3 skipped broker gate; vitest
102/102; tsc sạch; build pass; browser Chromium thật + backend/Vite:
palette 30 item, thêm data object/annotation/inclusive, search
"Loan" ra Review application và mở properties đầy đủ, auto-layout,
validate hiện 2 warning click được, minimap hiện, 0 pageerror.
Evidence `docs/evidence-design/57..60-bpmn-*.png` (PNG local).
Stack đã dừng, port sạch.

Còn thiếu/chưa parity: signal/escalation/conditional/link event,
complex gateway, data store/input/output, group artifact, bendpoint
kéo tay + DI waypoint cong, align/distribute mới ngang/giữa cơ bản,
auto-layout chưa xử lý pool/lane/subprocess lồng nhau và tránh chồng
artifact, minimap chưa vẽ viewport rectangle/kéo pan, revision diff
chưa so hai version lịch sử trên server (mới so bản đã lưu hiện tại),
where-used mới trong một process (chưa quét toàn app), data contract
chưa validate biến dùng trong condition/form, event
subprocess/transaction/compensation mới XML flags chưa test runtime
sâu, listeners/MI chưa có picker class/collection, chưa lock/
save-all/permission gate modeling.

## BPMN event còn thiếu + bendpoint + minimap + diff server + lock/save-all (2026-12-16)

- Palette 42 type: thêm signal start/catch/throw/boundary, escalation
  start/boundary/throw, conditional start/catch/boundary, link
  catch/throw. Properties signal name / escalation code / condition /
  link name / cancel host (`cancelActivity`). XML round-trip đầy đủ
  (root Signal/Escalation, event definition, FormalExpression);
  validator local cảnh báo thiếu cấu hình và link không cặp.
  Deploy/start thật PASS: signal boundary non-interrupting +
  conditional catch + signal throw; escalation throw trong subprocess
  + boundary escalation non-interrupting. Link event: XML chuẩn BPMN
  nhưng parser Flowable OSS không nhận `linkEventDefinition`, nên
  backend `LinkEventCompiler` compile cặp throw/catch cùng tên thành
  sequence flow trực tiếp khi deploy (XML lưu giữ nguyên); link không
  cặp deploy fail rõ ràng. Có test `deployCompilesLinkEventPairForEngine`.
- Bendpoint kéo tay: diagram-js BendpointsModule — chọn flow hiện
  handle tròn tại bendpoint và dấu `+` giữa segment, kéo để thêm/di
  chuyển, double-click bendpoint để xóa, qua command stack
  undo/redo. Waypoint giữa lưu vào graph `edge.waypoints`, DI waypoint
  XML `[anchor nguồn, ...waypoints, anchor đích]`, import đọc lại.
  Sửa bug cũ mất `kind: association` khi lấy graph từ canvas.
- Minimap sửa sai tọa độ: bản cũ viewBox bắt đầu 0,0, đoán size node,
  tâm edge lệch. Bản mới bounds từ kích thước node thật + waypoint +
  viewport, viewBox bắt đầu minX/minY, preserveAspectRatio meet với
  mapping pointer tính letterbox, edge polyline qua bendpoint, node
  container vẽ sau, viewport rectangle teal đồng bộ pan/zoom qua
  `canvas.viewbox.changed`, kéo minimap pan canvas, click nền nhảy
  tâm, click node chọn node.
- Diff hai version server: API `GET .../versions` (mới nhất trước,
  đủ content+xml) và `GET .../versions/{version}`, tenant isolation.
  UI chọn vA → vB, diff node/flow add/remove/change kèm field đổi
  (`props.*`, waypoints...), click item nhảy node, node đổi được
  highlight trên canvas. Diff local so bản đã lưu giữ ở dưới.
- Lock/save-all: bảng `modeling_lock` unique tenant/type/key, TTL
  5 phút, heartbeat 60s, owner từ `X-User` (thiếu -> `system`).
  `POST/DELETE/GET .../lock`; owner khác còn hạn -> 409
  `MODELING_LOCKED` nêu owner + hết hạn; unlock sai owner 409, không
  lock idempotent. Save có `expectedVersion` (tương thích ngược):
  lệch latest -> 409 `MODELING_VERSION_CONFLICT` nêu expected/actual;
  save khi người khác giữ lock -> 409. UI BPMN tự lock khi mở, nút
  lock/unlock kèm tooltip owner/hết hạn, banner xung đột + tải bản
  mới nhất, nhả lock khi đóng tab. Save-all trên thanh tab lưu mọi
  tab dirty đã đăng ký (BPMN/DMN/form/page), tab dirty chưa đăng ký
  (event/channel/service/data/SLA) được cảnh báo tên rõ ràng.
  DMN save cũng dùng expectedVersion (chưa có lock UI cho DMN).

Kiểm chứng: mvn 188 run / 185 pass / 3 skipped broker gate
(ModelingHttpTest 12/12 gồm versions/lock/conflict/link deploy);
vitest 106/106; tsc sạch; build pass; API smoke lock conflict 409,
stale save 409, deploy/start signal+conditional+link và escalation
200. Browser Chromium thật: palette 42, thêm signal/link/conditional,
minimap viewBox `-40 -40 1225 640` + viewport rect, kéo pan viewport
x 0 -> 245, bendpoint handle kéo cong flow và persist vào version
(diff v1->v2 hiện `~ flow start -> reviewApplication: waypoints`),
diff server v1->v2 liệt kê node thêm + highlight, lock button +
save-all hiện, save v3 với expectedVersion, 0 pageerror.
Evidence `docs/evidence-design/61..65-bpmn-*.png` (PNG local).
Stack đã dừng, port sạch.

Còn thiếu/chưa parity: complex gateway, data store/input/output,
group artifact, align/distribute cơ bản, auto-layout chưa pool/lane/
subprocess lồng/artifact, where-used một process, data contract chưa
validate biến, event subprocess/transaction/compensation runtime sâu,
listeners/MI picker, permission gate modeling, lock UI cho DMN/form/
page (API lock dùng chung type/key), save-all cho event/channel/
service/data/SLA editor.

## Toast + diff nổi + layout/routing sạch (2026-12-16)

- Banner warning/notice/error/lock thường trực trên canvas đã bỏ:
  toast antd góc trên phải tự tắt (success/info/warning/error, tối đa
  3), lock/conflict là notification có nút "Tải bản mới nhất".
  Problems panel đóng mặc định, chỉ mở khi bấm Validate, badge số
  problem trên nút Validate, nút đóng panel. Áp dụng DMN/Form/Page.
- Diff redesign: trước đây chưa follow Flowable (panel chữ lớn trên
  canvas, highlight một màu). Nay panel nổi gọn góc phải canvas:
  chọn vA→vB + nút chạy icon, đếm +/~ /− màu, danh sách icon màu
  add xanh/change vàng/remove đỏ, click highlight node (marker
  diff-add/diff-change trên canvas), local diff thu gọn. Chưa follow:
  version explorer đầy đủ (danh sách revision kèm tác giả/thời gian),
  so revision app-level, ghost node đã xóa trên canvas.
- Layout/routing: phân tích trung thực — diagram-js cho sắp xếp tự
  do như Flowable, nhưng seed/routing mặc định trước đây kém (đường
  chéo, palette click xếp chéo chồng nhau) nên nhìn như lỗi UI.
  Đã sửa: seed thẳng hàng tâm y=180, routing trực giao mặc định
  (cùng hàng thẳng, khác hàng gập khuỷu, boundary đi xuống, flow
  ngược vòng dưới; bendpoint tay giữ nguyên qua cờ manualWaypoints),
  snap grid + snap hình khi kéo (diagram-js snapping/grid-snapping),
  palette click đặt nối tiếp thẳng hàng, auto-layout cột rank căn
  tâm khoảng 200/140, node chưa nối hàng riêng, boundary bám host.
  User vẫn kéo tự do được.
- Sửa kèm: lock acquire race (StrictMode gọi hai lần) gây HTTP 500
  unique constraint — acquire/release/status synchronized.
- Kiểm chứng: vitest 106/106, tsc sạch, build pass, browser thật
  bấm từng nút toolbar BPMN 41/41 PASS (undo/redo, zoom/fit, lasso,
  align/distribute, auto-layout, search, minimap, diff, simulation
  step, validate+toast+badge+panel, lock, save, deploy, start,
  export/import, delete bật khi chọn, 0 pageerror, 0 banner).
  Evidence 66-toast-validate, 67-toolbar-toast, 68-diff-floating,
  69-layout-sach, 70-auto-layout.

## Diff highlight dễ nhìn (2026-12-16)

Research: quiet context/loud change, không chỉ dựa màu, ghost nét đứt
(kgdiff visual language; MaestroHub diff overlays; Camunda visual diff
xanh + symbol + Changes list click highlight; Flowable revision border
xanh/vàng/đỏ + hover chi tiết). Lỗi cũ: CSS stroke áp lên cả text
label nên chữ dày màu cam/xanh khó đọc.

Đã sửa: halo drop-shadow + viền dày + nền tint nhạt cho add/change,
badge tròn +/~/− góc node (diagram-js overlays), phần không đổi mờ
42%, node đã xóa hiện ghost nét đứt đỏ gạch tên tại vị trí cũ (không
vào graph/save), legend icon gọn trong panel, click danh sách focus +
pulse xanh (tôn trọng prefers-reduced-motion), label diff bỏ tiền tố
ký hiệu trùng icon, x/y gộp thành "vị trí". Simulation marker cũng
không còn nhuộm text.

Kiểm chứng: vitest 106/106, tsc sạch, build pass, browser Chromium
thật diff v1→v2 (+1 ~1 −3): badge 6 (3 canvas + 3 legend), add/change/
remove mỗi 1, dim 14, click change có focus marker, 0 pageerror.
Evidence `docs/evidence-design/71..72-bpmn-diff-*.png` (PNG local).

## Toggle Canvas/XML — 2026-12-16

- Toolbar BPMN/DMN thêm segmented icon Canvas|XML (DMN: Bảng|XML).
  Mode XML: editor code số dòng + highlight nhẹ, Tab chèn 2 khoảng trắng.
- Chuyển về Canvas/Bảng parse XML (BPMN qua bpmn-moddle, DMN qua
  dmnXmlToContent); lỗi parse toast và giữ mode XML, không mất nội dung.
- Save/Deploy/Validate/Start/Evaluate từ mode XML tự áp XML trước;
  Export lấy nguyên XML đang sửa; dirty dot tính cả sửa XML chưa áp.
- Kiểm chứng: vitest 108/108, tsc sạch, build pass, browser Chromium
  thật 10/10 PASS (toggle hai editor, sửa XML áp canvas/bảng, lỗi XML
  giữ mode, save từ XML), 0 pageerror. Evidence 73–76.

## CMMN editor đợt đầu — 2026-12-16

- Canvas diagram-js (MIT, không watermark) thay placeholder: palette
  Containers/Tasks/Events/Milestones — stage, plan fragment, human /
  process / case / decision task, user event listener, timer event,
  milestone. Stage/plan fragment là container, kéo node vào/ra đổi
  parent theo hình học; context pad connect/append/duplicate/delete,
  undo/redo, zoom fit/in/out, lasso, align/distribute, lock + save-all.
- Sentry entry/exit là edge dashed + diamond tại target (entry trắng,
  exit đen), label standardEvent/condition; properties panel ít chữ +
  tooltip: kind, standardEvent, condition, label. Node properties:
  assignee/candidates, form/SLA/service/event/data reference,
  process/case/decision key + mapping in/out, timer duration,
  repeatable/required/manual activation, discretionary, completion,
  autoComplete, documentation. Where-used reference chips.
- Toggle Canvas/XML như BPMN; import/export `.cmmn` qua vendored
  cmmn-moddle schema MIT + wrapper (packaging gốc hỏng). XML sinh
  planItem/definition, entry/exit criterion + sentry onPart/ifPart,
  itemControl, planningTable/discretionaryItem, flowable:in/out,
  sr:reference giữ form/SLA/service/event/data/process/case/decision
  key + mapping/completion/parent discretionary, DI shape+label/edge.
- Backend modeling type `cmmn`: CmmnValidator (node type, parent
  stage/cycle, sentry kind/source/target/standardEvent/condition,
  reference/timer/assignee warning, XML case id), deploy/start thật
  Flowable CMMN engine tenant-scoped, seed `loanCase` (stage Review,
  approve user-event → review human task form/SLA, timer PT4H,
  milestone, discretionary plan fragment, cancel exit sentry) +
  Design registry model cạnh `customerCase`.
- Kiểm chứng: mvn 192 run / 0 fail / 3 skipped (broker gate),
  vitest 116/116, tsc sạch, build pass, browser Chromium thật PASS
  canvas/sentry properties/validate/XML toggle/apply/deploy/start
  case thật (caseInstanceId trả về), 0 pageerror. Evidence
  `docs/evidence-design/77..81-cmmn-*.png` (PNG local).
- Partial: completionCondition chỉ lưu sr:reference, chưa sinh exit
  sentry tự động; sentry source discretionary giữ qua sr:reference
  (engine chỉ thấy ifPart); chưa trigger user-event/plan discretionary
  từ Work/modeling API; chưa validate tồn tại thật process/case/
  decision reference; chưa diff/minimap/search như BPMN; planningTable
  lồng trong humanTask khi import bị bỏ qua.

## CMMN backend parity: case runtime + reference validation (2026-12-16)

- Case runtime API (tenant isolation, case tenant khác = 404
  `MODELING_CASE_NOT_FOUND`): `GET /api/modeling/cases/{id}/view`
  (case info, variables, planItems gồm id/elementId/definitionId/name/
  type camelCase/state/stageInstanceId+stageDefinitionId+stageName/
  discretionary, `userEvents` triggerable, `discretionaryItems`
  available/enabled), `POST .../user-events {planItemDefinitionId}`
  (completeUserEventListenerInstance, trả view mới; definition lạ 404
  `MODELING_PLAN_ITEM_NOT_FOUND`, không phải user-event/đã occur 409,
  thiếu id 400), `POST .../discretionary {planItemDefinitionId}`
  (enable+start, trả view mới; lạ 404, không discretionary/đã plan/
  stage cha chưa active 409).
- Phát hiện engine: Flowable OSS converter bỏ qua
  planningTable/discretionaryItem (không tạo instance), planFragment
  không có lifecycle (con chạy ngay). Deploy compile bản sao XML
  (`DiscretionaryItemCompiler`, XML lưu giữ nguyên như LinkEventCompiler):
  discretionaryItem -> planItem manualActivationRule trong stage cha
  (planningTable lồng humanTask hoist lên stage), discretionary
  planFragment -> stage autoComplete. Deployment cũ không có instance
  thì view tổng hợp entry available từ graph + plan fallback inject
  plan item qua DynamicCmmnService (không có plan item trong model thì
  409 yêu cầu redeploy). Case không có modeling definition: discretionary
  suy từ plan item available không phải listener/milestone (partial:
  manual-activation thường cũng lọt).
- CmmnValidator nhận tenant (validate endpoint trước đây bỏ tenant):
  reference process/case/decision (modeling definition), form, SLA,
  caseViewPageKey (page) check tồn tại thật trong tenant qua
  `CmmnReferenceChecker` (repo form/sla/page + modeling exists, không
  circular) — thiếu = warning `CMMN_*_REFERENCE_NOT_FOUND`, không phá
  seed/draft. securityPolicyKey/sequenceKey format-only (chưa có
  registry), businessStatus format, caseProps
  (initiator/candidateStarterGroups), data contract `variables`/
  `dataContract` name/type/trùng, discretionaryParentId owner
  stage/humanTask + cờ discretionary.
- Completion condition: validator check format `${...}` đóng, chỉ
  stage/planFragment mới có hiệu lực, XML thiếu exit sentry
  `<nodeId>_completionSentry` thì warning
  `CMMN_COMPLETION_SENTRY_MISSING`. Test deploy/start XML dạng frontend
  sinh: stage A exit khi `reviewed=true`, stage B/task B active.
- Kiểm chứng: `ModelingHttpTest` 18/18 (3 test mới: case view +
  trigger approve -> reviewLoan active + plan additionalChecks ->
  fragment/requestDocuments active + 404/409/400 + tenant isolation;
  reference existence + caseProps/dataContract + tenant khác không thấy
  seed; completion exit sentry deploy/start), Design/FormWorkPage/
  HttpFlow 18/18. Chạy `mvn -o` offline (lần đầu phải online tải
  surefire vào local repo sau restart).
- Partial còn lại: security/sequence chưa registry nên chưa check tồn
  tại; discretionary suy từ graph bản lưu mới nhất (lệch version đã
  deploy có thể sai); chưa diff/minimap/search CMMN như BPMN (frontend);
  sentry source discretionary engine chỉ thấy ifPart.

## CMMN parity bổ sung editor + Work case view (2026-12-16)

| Hạng mục | Trạng thái |
|---|---|
| Diff server/local + highlight/badge/ghost/dim | Done |
| Minimap viewport pan, search, auto-layout | Done |
| Case simulation step/play/reset/trigger/log | Done (không chạy service/process/decision thật, timer không tự occur) |
| Trigger user-event + plan discretionary API/Work | Done |
| completionCondition sinh exit sentry | Done |
| Validate reference process/case/decision/form/SLA/page | Done (warning khi thiếu) |
| Work case view stage/task/milestone/quick menu | Done |
| Security/sequence/business status/case view/data contract properties | Partial: lưu/roundtrip/validate format, security/sequence chưa registry/runtime enforcement |
| Revision diff, where-used | Done trong model |
| Import planningTable lồng humanTask/table | Partial: import đủ, export flatten nhóm lồng |
| Sentry source discretionary | Partial: giữ reference, engine chỉ thấy ifPart |

- Editor: panel Case securityPolicyKey/sequenceKey/businessStatus/
  caseViewPageKey/initiator/candidateStarterGroups/category/documentation/
  data contract; node properties tương ứng; validate client format;
  planning-table owner; completion exit sentry roundtrip.
- Work: case view cây stage/task/milestone/user-event theo trạng thái,
  quick menu Event/Plan, variables, refresh/toast; case modeling gần
  nhất được nhớ localStorage để mở view nếu Work list chưa liệt kê.
- Kiểm chứng tích hợp: mvn 195 run / 192 pass / 3 skipped broker gate;
  vitest 140/140; tsc sạch; build pass; browser Chromium thật PASS
  auto-layout/search/simulation/diff/deploy/start, Work case view hiện
  Event(2)/Plan(2), API plan additionalChecks và trigger approveLoan
  làm reviewLoan active, 0 pageerror. Evidence 82..88-cmmn/work-*.png.
- Chưa parity đầy đủ: app package deploy, security policy/sequence
  runtime, case view page tùy biến sâu, version explorer tác giả/thời
  gian, permission gate modeling, simulation runtime thật.

## Bổ sung element BPMN 42→61 + CMMN 9→17: đối chiếu OMG/Flowable/Camunda (2026-12-16)

Research/review theo OMG BPMN 2.0.2 / CMMN 1.1, docs Flowable (Process
Editor liệt kê gateway exclusive/inclusive/parallel/event-based, artifact
data object/group/annotation; Case Editor liệt kê human/case/process/
untyped/service/script/decision/HTTP task + user/timer event listener) và
Camunda model API (có class complexGateway/conversation/callConversation/
subConversation trong model API, nhưng engine không execute
choreography/conversation/complex như process thường):
<https://documentation.flowable.com/latest/reactmodel/user/design/bpmn-editor>,
<https://documentation.flowable.com/latest/reactmodel/user/design/cmmn-editor/index.html>,
<https://docs.camunda.org/javadoc/camunda-bpm-platform/7.20/org/camunda/bpm/model/bpmn/instance/package-use.html>,
<https://www.flowable.com/open-source/docs/cmmn/ch06-cmmn>.

### BPMN

| Nhóm element | OMG BPMN 2.0.2 | Flowable editor/engine OSS | Camunda modeler/engine | Hiện có ở ta (61 type) | Thiếu / partial |
|---|---|---|---|---|---|
| Event start/catch/throw/boundary/end: none, message, timer, signal, escalation, conditional, link, error, terminate, compensate, cancel | Có đủ | Engine chạy phần lớn; link không parse (ta compile cặp throw/catch khi deploy) | Modeler vẽ đủ; engine chạy phần lớn, link là off-page connector | Đủ, gồm boundary cancel + cancel end mới; validator cảnh báo cancel ngoài transaction subprocess | Event subprocess/transaction/compensation runtime chưa test sâu |
| Multiple / parallel multiple event | Có (nhiều event definition) | Không nằm trong gateway/event list chính thức của editor; engine không execute tin cậy | Model API có, engine hạn chế | Mới: multipleStart/Catch, parallelMultipleCatch, multipleBoundary + `eventDefinitions` text, XML round-trip | **Modeling-only: deploy bị chặn** (`BPMN_MODELING_ONLY_NOT_DEPLOYABLE`) |
| Task: user/service/script/send/receive/manual/generic/business rule/call activity (+ DMN task là extension Flowable) | Có đủ | Đủ; business rule cần Drools/KIE, DMN qua serviceTask `flowable:type="dmn"` | Đủ; business rule gắn DMN decision | Đủ, thêm generic `task` + `businessRuleTask`; DMN task riêng | Business rule **deploy bị chặn** (không Drools; dùng DMN task); generic task chưa có implementation picker |
| Gateway exclusive/parallel/inclusive/event/complex | Có đủ 5 | Docs chỉ liệt kê 4 (không complex) | Model API có complexGateway + activationCondition; engine không chạy như gateway thường | Đủ 5, complex có `activationCondition` | Complex **deploy bị chặn** (`BPMN_ENGINE_NOT_SUPPORTED` warning + chặn deploy) |
| Subprocess expanded/collapsed, event subprocess, transaction, ad-hoc, call activity | Có đủ | Có; ad-hoc là extension riêng | Có expanded/collapsed/event/transaction; ad-hoc hạn chế | Subprocess + event/transaction/compensation flags XML, call activity | Chưa ad-hoc subprocess, standard loop; event/transaction runtime sâu chưa chứng minh |
| Pool/lane, collaboration, message flow | Có | Có | Có | Có, message flow xuyên pool | Pool phụ không executable; chưa participant multiplicity/interface/operation |
| Artifact: data object/store/input/output, group, text annotation, association, data association | Có đủ | Editor nêu data object/group/annotation; data store/input/output ở mức XML/engine | Modeler có data object/store/input/output/group/annotation | Đủ, mới thêm dataStore/dataInput/dataOutput/group + data association; props dataName/isCollection/capacity/groupCategory | Data object reference/collection marker, ioSpecification từng task, itemDefinition chưa sâu; data association chưa validate biến |
| Choreography task/sub/call | Diagram type riêng, participant band 2 phía | Không phải process editor/engine execute | Model API có; không execute như process | Mới 3 type, XML sinh root choreography riêng, import choreography-only đọc được | **Partial + modeling-only deploy chặn**: nằm chung canvas process, chưa participant band/message đầy đủ, chưa diagram choreography riêng |
| Conversation/sub/call | Collaboration diagram riêng, conversation link/association | Không execute | Model API có conversation/sub/call; không execute | Mới 3 type, XML collaboration/conversations, participantName/calledElement | **Partial + modeling-only deploy chặn**: chưa conversation link/association edge, chưa global conversation |
| Connector sequence/message/association; MI, compensation handler | Có | Có | Có | Có; MI parallel/sequential + collection/element/completion, compensation boundary/end | Chưa conversation link, compensation association handler riêng, loop cardinality/standard loop |

### CMMN

| Nhóm element | OMG CMMN 1.1 | Flowable Case Editor/engine OSS | Camunda (CMMN modeler cũ/engine) | Hiện có ở ta (17 type) | Thiếu / partial |
|---|---|---|---|---|---|
| Stage, plan fragment, milestone, sentry entry/exit (onPart/ifPart) | Có | Có; planFragment không có lifecycle runtime | Có | Đủ, sentry standardEvent/condition, completion exit sentry | Sentry source discretionary engine chỉ thấy ifPart |
| Task human/process/case/decision/untyped | Có | Editor liệt kê đủ | Có | Đủ (untyped `task` mới) | Validate reference là warning, chưa chặn deploy khi thiếu đích |
| Service/script/HTTP task | Không phải OMG gốc (task + implementation) | Extension Flowable `cmmn:Task` + `flowable:type`, editor liệt kê | Extension tương tự | Mới 3 type: delegate/class/expression, scriptFormat/script, http method/url/headers/body; deploy/start test thật (script/http sau sentry) | HTTP chưa test gọi thật; service chưa picker delegate/class |
| Listener user/timer | Có | Editor liệt kê user/timer | Có | Đủ, timer duration/cycle | Timer cycle giữ sr:reference |
| Listener signal/variable/generic event | Generic eventListener là OMG; signal/variable là extension | Extension Flowable `cmmn:eventListener` + attr/extension flowable | Hạn chế | Mới 3 type: signalRef, variableName/changeType, channelKey/correlation; deploy/start test thật | Generic chưa chứng minh nhận event từ channel runtime end-to-end |
| Planning table + discretionary item (stage/human task) | Có, kèm applicability rule | Engine converter bỏ qua planningTable/discretionaryItem (ta compile khi deploy) | Có ở mức model | Có discretionary + discretionaryParentId, import planningTable lồng humanTask, plan qua API/Work | **Partial**: export flatten nhóm planning table lồng; chưa applicabilityRule; discretionary suy từ graph bản lưu mới nhất |
| Case file item / case file model | Có: caseFileItem, definition, multiplicity, onPart transition | Engine OSS không chạy case file | Model có, runtime hạn chế | Mới `caseFileItem`: definitionType/multiplicity, XML caseFileModel, sentry transition create/update/delete/... | **Partial + deploy bị chặn** (`CMMN_CASE_FILE_ITEM_NOT_SUPPORTED`): chưa caseFileItem con/definition chi tiết, engine không execute |
| Item control repetition/required/manual activation/completion-neutral | Có kèm rule condition | Có một phần | Có một phần | Repeatable/required/manualActivation flag + discretionary | Chưa condition cho từng rule, chưa completionNeutralRule, chưa lifecycle listener, caseRoles, text annotation/connector CMMN |

### Modeling-only / deploy chặn (không im lặng bỏ qua)

- BPMN modeling-only (vẽ/import/export XML được, validate báo lỗi
  `BPMN_MODELING_ONLY_NOT_DEPLOYABLE`, deploy 422 nêu rõ): multipleStart,
  multipleCatch, parallelMultipleCatch, multipleBoundary,
  choreographyTask, subChoreography, callChoreography, conversation,
  subConversation, callConversation.
- BPMN engine-unsupported (validate warning `BPMN_ENGINE_NOT_SUPPORTED`,
  deploy chặn): complexGateway, businessRuleTask.
- CMMN caseFileItem: validate warning `CMMN_CASE_FILE_ITEM_NOT_SUPPORTED`,
  deploy chặn; XML vẫn round-trip qua caseFileModel, không sinh planItem.
- Partial đáng chú ý: choreography/conversation chưa participant
  band/link diagram riêng; caseFileItem chưa cây con/definition;
  planning table chưa applicabilityRule và export flatten nhóm lồng.

### Kiểm chứng tích hợp đợt này

- Sửa lỗi compile phát sinh khi tích hợp: trùng tên biến lambda `entry`
  trong `BpmnValidator.validateExtended` → đổi thành `definition`.
- mvn `-o` offline: 197 run / 194 pass / 3 skipped (broker gate), gồm
  `validateAndDeployBlockModelingOnlyBpmnElements` và
  `cmmnExtraElementsValidateDeployStartAndCaseFileBlocked`.
- vitest 151/151 (14 file), tsc sạch, build pass (chunk lớn >500 kB là
  warning cũ).
- Browser Chromium thật + backend/Vite: 32 PASS / 0 FAIL, 0 pageerror —
  palette BPMN đúng 61 type (19 type mới hiện diện), thêm 7 element mới
  lên canvas (Complex/Data store/Group/Business rule/Multiple start/
  Choreography task/Conversation, 14→21 element); palette CMMN đúng 17
  type (8 type mới hiện diện), thêm 5 element mới lên canvas (Service/
  HTTP/Signal/Variable/Case file item). Evidence
  `docs/evidence-design/89-bpmn-palette-61.png`,
  `90-bpmn-elements-moi-canvas.png`, `91-cmmn-palette-17.png`,
  `92-cmmn-elements-moi-canvas.png` (PNG local, snapshot không push
  binary). Không save các element test lên seed. Stack đã dừng, port sạch.

Còn thiếu/chưa parity sau đợt này: ad-hoc subprocess + standard loop,
conversation link/association, participant band choreography, data
object reference/ioSpecification sâu, CMMN applicabilityRule/
completionNeutralRule/rule condition/lifecycle listener/caseRoles,
caseFileItem runtime, HTTP task gọi thật, generic event listener nhận
channel runtime, app package deploy, permission gate modeling,
security/sequence registry/runtime.

## Partial tiếp: palette fix + ad-hoc/loop + CMMN rules + package/permission/security (2026-12-16)

- **Left panel palette hết break:** component `ModelingPalette` dùng chung
  BPMN/CMMN, nhóm collapsible + search lọc, panel cao khớp canvas
  (564px), `overflow-y:auto` cuộn độc lập, sticky, tile ellipsis không
  vỡ; canvas không bị 62/17 item đẩy dài. Browser thật: palette BPMN
  clientHeight 564 / scrollHeight 1910, scrollTop 0→600; CMMN 564/626;
  0 pageerror. Evidence `93..95-*-palette-scroll*.png`.
- **Ad-hoc subprocess:** type riêng `adHocSubProcess` (container, glyph
  `~`), props ordering/completionCondition/cancelRemainingInstances,
  XML roundtrip; engine Flowable OSS chạy thật (execute/complete qua
  API `/api/modeling/processes/{id}/adhoc*`, tenant 404, chưa enabled
  409). Graph cũ `subProcess+adHoc` normalize.
- **Standard loop:** props loopType/loopCondition/loopMaximum/
  loopTestBefore, XML `standardLoopCharacteristics`, marker `↻`, loại
  trừ MI. Engine OSS bỏ qua standard loop (probe chạy 1 lần) nên deploy
  compile thành gateway loop-back + counter listener; shape không
  compile được chặn 422 `BPMN_LOOP_NOT_COMPILABLE`, không fake.
- **CMMN applicability/completion-neutral/caseRoles:** props + panel +
  XML roundtrip (bổ sung CompletionNeutralRule vào vendor schema);
  applicability enforce ở modeling runtime (lọc discretionary + chặn
  plan 409, grammar điều kiện nhỏ, ngoài grammar fail-open + warning).
  Partial trung thực: completion-neutral chỉ stored/modeling (XSD engine
  reject, strip khi deploy + warning), caseRoles deploy được nhưng
  engine ignore group mapping, chưa authorizedRoleRefs/performerRef.
- **App package deploy:** `POST /api/design/apps/{appKey}/package/deploy`
  snapshot + deploy 12 type theo thứ tự dependency, manifest/version,
  status/versions, rollback redeploy snapshot cũ; lỗi từng model ghi
  FAILED, package DEPLOYED/PARTIAL/FAILED (không atomic xuyên engine).
  UI nút Rocket/Rollback + `package vN` cạnh app selector, 403 toast riêng.
- **Permission gate + security runtime:** read cần
  access-design/access-modeling/admin, write cần
  access-modeling-write/admin, thiếu 403 `MODELING_FORBIDDEN`; dev
  allowance rõ ràng cho groups rỗng + bundle seed cũ (xoá khi frontend
  seed thêm access-modeling-write). Security policy registry
  `/api/design/security-policies` allowedGroups, enforcement start
  process/case + trigger + plan theo securityPolicyKey; chưa định nghĩa
  policy thì warning không chặn (partial). Vẫn header stand-in OIDC.
- Kiểm chứng: mvn 204 run / 0 fail / 3 skipped broker gate
  (ModelingBatchHttpTest 7/7); vitest 164/164; tsc/build pass; browser
  Chromium thật palette scroll BPMN/CMMN 0 pageerror.
- Còn partial: completion-neutral/caseRoles runtime, applicability
  grammar mở rộng, package atomic, OIDC thật thay header stand-in,
  authorizedRoleRefs, conversation link/participant band, data
  ioSpecification sâu, HTTP task gọi thật, generic listener channel e2e.

## Must batch: OIDC/security/sequence/CMMN runtime/HTTP/simulation/lock/layout/where-used/package (2026-12-16)

| Must | Trạng thái |
|---|---|
| OIDC thật | Done code+test JWT giả lập: resource server, issuer/JWKS env, claim user/groups/tenant, header chỉ dev-header profile; chưa test IdP thật, frontend chưa gửi Bearer |
| Security/sequence runtime | Done: policy chưa định nghĩa chặn 422; sequence registry CRUD/next/batch concurrency-safe; sequence chưa gắn expression |
| CMMN completion-neutral/caseRoles | Done runtime compile + enforcer 403; partial sibling terminate/neutral muộn |
| HTTP/generic listener thật | Done guarded HTTP + channel e2e test; partial DNS rebinding khi không allowlist |
| Simulation script/DMN/service thật | Done backend API sandbox/timeout + boundary/timer; client trigger UI; process/call pass-through |
| Lock/save-all mọi editor | Save-all đủ editor; lock bpmn/cmmn/dmn (API modeling), editor khác chưa API lock |
| Auto-layout lồng | Done pool/lane/subprocess/artifact đệ quy + test |
| Where-used toàn app/version explorer | Done quét app; author backend chưa trả thì hiện — |
| App package atomic | Done snapshot/compensate ROLLED_BACK/FAILED; không transaction xuyên engine, chưa baseline thì không un-deploy |

Kiểm chứng tích hợp: mvn 226 run / 223 pass / 3 skipped broker gate;
vitest 177/177; build pass; browser Chromium thật Design + BPMN
loanApproval 0 pageerror, evidence 96..97-must-*.png; API smoke
sequence next + simulation step PASS. Stack đã dừng, port sạch.

## Should + giới hạn engine compile + simulation sâu (2026-12-16)

| Hạng mục | Trạng thái |
|---|---|
| Choreography participant band/diagram riêng | Done frontend: band initiating/non-initiating, message, filter diagram; >2 participant chỉ giữ 2 đầu khi import |
| Conversation link/global | Done frontend XML; execute modeling-only chặn rõ |
| Data reference/collection/ioSpecification/itemDefinition | Done props/XML/render marker |
| Participant multiplicity/interface/operation | Done props/XML |
| Planning table lồng | Done export/import giữ nhóm lồng 2 cấp |
| DMN DRD/decision service | Done frontend nhiều decision/requirement/evaluate service; engine chỉ decision chính |
| Multiple/parallel multiple event | Compile deploy: OR gateway/boundary riêng, parallel join; shape không an toàn 422 |
| Complex gateway | Compile activation đếm token/inclusive; grammar ngoài phạm vi 422 |
| Choreography execute | Compile send/receive pair, sub/call; thiếu participant/message 422 |
| Conversation execute | Modeling-only, deploy chặn 422 (không semantics executable an toàn) |
| Case file runtime | Compile variable/enforcer/sentry transition; delete on-part 422 |
| Simulation process/call/case thật | Done start con thật/poll/complete/merge variables; async timer trong con partial |

Kiểm chứng tích hợp: mvn 239 run / 236 pass / 3 skipped broker gate;
vitest 193/193; tsc sạch; build pass; browser Chromium thật Design +
DMN Bảng/DRD toggle 0 pageerror, evidence 98..100-*.png. Stack đã dừng,
port sạch.

## Conversation execute: compile overlay (2026-12-16)

Nghiên cứu BPMN 2.0.2 clause 9.4: conversation/sub-conversation/call
conversation là **logical grouping của các message exchange liên
quan** (`messageFlowRefs`, `participantRef`/conversation link,
correlation key) — không có token, thứ tự, start/end hay execution
semantics riêng. Bịa send/receive pair như choreography task là
fake (choreography task có initiating participant + message nên
compile được; conversation không khai báo cả hai). Flowable
Enterprise/Camunda cũng không execute conversation như process.

Fix được ở tập con xác định — **conversation overlay trên model
executable** (`ConversationCompiler`, chạy trước
`ChoreographyCompiler` khi deploy, XML lưu giữ chuẩn):

| Shape | Kết quả |
|---|---|
| Conversation/sub/call overlay process executable (hoặc choreography compile được), grouped message flow đã vẽ | Deploy được: node/link strip khỏi bản deploy, grouping ghi `sr:conversation` extension metadata trên process (query được ở deployed definition), exchange đã vẽ (message flow/message event) chạy thật trên engine |
| Call conversation, called collaboration/global conversation có trong cùng model | Compile như trên; participantAssociation/correlationKeyRef dangling thì 422 |
| Pure conversation diagram (không process/choreography flow) | 422 `BPMN_CONVERSATION_NOT_COMPILABLE`: không có gì để chạy, không bịa thứ tự/message |
| `messageFlowRefs`/`participantRef`/conversation link dangling | 422 nêu rõ ref thiếu; exchange phải vẽ thật thì mới chạy |
| Global conversation còn participant/message flow | Bản deploy đổi thành collaboration thường; collaboration rỗng sau strip bị bỏ |

Semantics giữ: participant, nhóm message flow, correlation ref,
cấu trúc sub/call (metadata `parentId`/`calledCollaborationRef`),
exchange chạy đúng như đã vẽ. Semantics không có/không bịa: thứ tự
exchange, token/instance riêng cho conversation, correlation
runtime riêng ngoài message name đã vẽ. Frontend: prop
`messageFlowRefs` (id message flow cách nhau dấu phẩy) export/import
XML round-trip, field "Message flows" trong properties, local
problem chỉ còn pure conversation diagram; validator backend báo
`BPMN_CONVERSATION_NOT_COMPILABLE` cho pure diagram.

Kiểm chứng: test mới `conversationOverlayDeploysAndGroupedExchangeRuns`
(deploy + metadata ở deployed definition + message exchange chạy
thật tới user task rồi kết thúc) và
`pureAndDanglingConversationShapesBlockDeploy` (pure/dangling
messageFlowRef/call thiếu called đều 422) trong
`ModelingEngineLimitsTest`. Full suite: mvn 241 run / 238 pass /
3 skipped broker gate; vitest 193/193; tsc sạch; build pass;
browser Chromium thật thêm Conversation từ palette, field
Message flows/Participants hiện, 0 pageerror, evidence
101..102-conversation-*.png (PNG local). Stack đã dừng, port sạch.

## E2E sample BPMN/CMMN/DMN deploy + runtime (2026-12-16)

Bộ model mẫu giàu element ở `docs/modeling-e2e/` (graph JSON + XML sinh
từ code editor + `run_e2e.py` + báo cáo): DMN DRD 2 decision +
decisionService, BPMN script/DMN/service/gateway/user task form-SLA/
boundary timer/message catch, CMMN stage/human/user event/milestone/
discretionary/sentry/decision task. Round-trip import giữ đủ
node/edge; API E2E 29/29 PASS (evaluate 2 nhánh, approve/reject/timer
PT30S với async executor bật khi test, trigger user event, plan
discretionary, milestone). Browser evidence 103..105-e2e-*.png.

Lỗi thật phát hiện và đã sửa: DMN decisionService làm evaluate theo
key fail (strip khi deploy), thiếu groovy-jsr223 cho script task, service
task thiếu sr:service/mapping, user/human task thiếu
form:reference/sla:reference/flowable:formKey, CMMN decision/process
task thiếu khai báo externalRef, DMN default tenant không resolve từ
CMMN case (deploy thêm bản tenant default), thiếu API correlate
message/complete task (đã thêm), lock double-acquire race 500 (retry
transaction mới). Partial: DI shape inputData/CMMN definition bị engine
cảnh báo invalid reference (image không lưu), boundary timer cần async
executor bật (mặc định vẫn tắt), DMN validator warning id decision phụ.

## CMMN Lifecycle mode (2026-12-16)

Segmented `Lifecycle | Diagram | XML` trong CMMN editor (mặc định Lifecycle).
CMMN graph vẫn source of truth; Lifecycle là projection Stage/Process/Step
kiểu Pega: chevron primary stage, alternate stage hàng dưới với entry
condition + return stage/condition (connector ⤵/↩, entry ghi sentry
generated từ return stage), process là planFragment thật, step card kéo
thả sắp xếp giữa stage/process. Thêm/xóa/đổi tên stage/process/step rõ
ràng (xóa stage/process không xóa step — step thành orphan/về stage cha).
Thứ tự step sinh sentry entry generated đánh dấu `generated` +
`sr:sentryGenerated` trong XML; sentry tay giữ nguyên. Metadata
`lifecycleKind/Order/Process/Condition/EntryCondition/ReturnStageId/
ReturnCondition` round-trip qua `sr:reference`.

Quy tắc dấu check vs số: stage completed (simulation trong editor, trạng
thái thật ở Work) hiện dấu check; stage đang chạy/chưa tới hiện số thứ tự
(current tô accent). Tooltip trên chevron giải thích.

Panel Lifecycle: persona/candidates/form/SLA/điều kiện/optional/repeatable + mục
"Thêm" gồm mọi property node (candidates, service/
operation/event/data/process/case/decision reference, mapping in/out,
timer/signal/variable/channel/correlation, delegate/class/expression/
script/HTTP, definition/multiplicity, applicability/completion-neutral/
completion condition, security/sequence/business status/case view/
category/documentation), decorator required/manual/autoComplete/blocking
và sentry editor (kind/condition/standardEvent, thêm/xóa). Phần tử
advanced vẫn hiện card + badge mở Diagram, không ẩn/xóa. Work case view
thêm chevron runtime theo trạng thái stage thật.

Kiểm chứng: vitest 203/203 (lifecycle.test 8 test: projection primary/
alternate, thêm/xóa/reorder stage/process/step, patch config, alternate
entry/return, sentry editor, XML round-trip metadata+generated+advanced),
tsc sạch, build pass, mvn 243 run / 0 fail / 3 skipped broker gate.
Browser Chromium thật + backend: mở Loan Case ở Lifecycle, sửa tên step,
chuyển Diagram thấy tên mới, XML thấy thay đổi, Deploy v2 thật, start case
thật trả caseInstanceId, Work chevron stage Review đang chạy, 0 pageerror.
Evidence `docs/evidence-design/106..112-lifecycle-*.png` (PNG local).
Partial: return của alternate là metadata + connector (CMMN không có
re-entry stage native; entry sentry generated chạy thật, return condition
chưa sinh exit sentry riêng), process mặc định "Steps" cho step trực tiếp
dưới stage không phải planFragment, drag HTML5 chưa test bằng chuột thật
(logic move có unit test).

### Mapping thuật ngữ Lifecycle ↔ CMMN/BPMN (một khái niệm, một field)

Nhãn UI/tooltip chỉ dùng tên chuẩn CMMN/BPMN, không dùng thuật ngữ
Pega (Persona/Optional/điều kiện vào/process nhóm).

| Lifecycle/Pega | Chuẩn CMMN/BPMN | Field dùng chung |
|---|---|---|
| Persona | Assignee; Candidate groups; Case roles | `assignee` + `candidates` (XML `candidateGroups`) + case `caseRoles` |
| Điều kiện vào | Entry criterion (sentry) `ifPart`; applicabilityRule cho discretionary | Sentry generated condition, đồng bộ `lifecycleCondition` metadata |
| Process (nhóm step) | Plan fragment / Stage | planFragment thật; `lifecycleProcess` chỉ là nhãn nhóm step trực tiếp dưới stage |
| Process task (step) | CMMN processTask gọi BPMN process | `processKey` |
| Optional | Discretionary item trong planning table | `discretionary` |
| Alternate stage | Stage + entry sentry điều kiện rẽ nhánh | `lifecycleKind=alternate` + entry sentry generated |

Ba mode Lifecycle/Diagram/XML sửa cùng graph: Assignee/Candidate
groups/Case roles/Entry criterion (sentry)/Plan fragment/alternate
hiện ở cả Lifecycle và Diagram properties với
cùng tên/cùng giá trị, XML giữ qua `sr:reference` + assignee chuẩn.
Step chưa thuộc stage nào hiện nhóm "Step ngoài stage".

### Lifecycle board layout (8 stage)

Chevron và cột step dùng cùng lưới cột 220px (+ cột thêm stage 120px)
trong một board scroll ngang + dọc; chevron sticky trên cùng, panel phải
cố định ngoài board. Mỗi stage một nút `+ Step` dashed cuối cột mở
dropdown Step / Plan fragment / Process task. Plan fragment chỉ là nhãn
nhóm nhỏ trên các step của nó (không card/header riêng, không nút
thêm/xóa trên board); gán step vào fragment qua field Plan fragment
trong properties, dữ liệu/XML giữ nguyên. Cột stage đang chọn/đang chạy
highlight nhẹ. Evidence `120..122-lifecycle-*.png`: 8 stage, stage đầu
12 step, tọa độ trái chevron = cột step trước/sau scroll, panel không
dịch chuyển, 0 pageerror.

### Lifecycle P1 preset/approval/transition/form (2026-12-16)

Dropdown `+ Step` chia Người (Human task · Form, Approval) / Tự động
(Service task, Decision task, Send email · chưa SMTP, Process task,
Case task, Wait · Timer) + Plan fragment. Preset sinh node CMMN chuẩn
ngay; `lifecyclePreset` chỉ metadata hiển thị. Email là script task ghi
`emailQueued=true` kèm To/Subject/Body, chưa gửi SMTP thật.

Approval có On approve/On reject chọn stage đích; regenerate sinh entry
criterion generated `${outcome == 'approve'|'reject'}` từ approval task.
Sentry tay cùng source/target/kind không bị sinh trùng/ghi đè.

Stage transition Auto/User event/Resolve case: Auto sinh entry sentry
stage trước complete (approval routing thì condition outcome), User sinh
user event listener thật `Chuyển <stage>` trong stage trước + entry sentry
occur (Work trigger qua Event menu, chevron hiện transition), Resolve
sinh exit sentry tới primary stage còn lại khi stage complete.

Configure form trong panel human task: tải form definition thật, thêm/xóa
field name/label/type/required/read-only rồi deploy version mới qua
`/api/forms`; nút Form builder mở tab form model tương ứng trong Design.
Metadata preset/approval/transition/email round-trip XML `sr:reference`
và hiện ở Diagram properties cùng tên.

Verify P1: vitest 205/205 (19 file), lifecycle 10/10, tsc + build PASS,
mvn 243 run/0 fail/3 skipped. Browser Chromium evidence
`123-lifecycle-preset-dropdown.png`, `124-lifecycle-approval-form.png`
(Approval + On approve Review + thêm field `approvalNote` deploy form
thật), `125-lifecycle-transition.png` (Review = User event),
`126-lifecycle-deploy-start.png` (deploy v2 + start case thật
`9ec38b4f-f96e-11f1-8fa2-72dc7c342ffd`), `127-lifecycle-work-transition.png`
(Work task Approval + case view chevron `Review · user`, Event menu có
user event chuyển stage); 0 pageerror. Case start seed `outcome=""` khi
model có approval để sentry outcome evaluate được trước khi task xong.
Partial: email chưa SMTP; Form builder chỉ mở khi có form model cùng
key trong app; thứ tự chevron Work theo plan item engine, có thể khác
thứ tự cột Lifecycle khi thêm stage mới.

### Lifecycle P2+P3 automation/routing/approval-link (2026-12-16)

P2: Send email là serviceTask `automationKind=email` delegate
`${lifecycleAutomationTask}` vào module `notification`: queue chung
QUEUED/SENT/FAILED (cùng queue với SLA email action + API test-send),
render template `${var}`, gửi SMTP thật qua cấu hình duy nhất
`spike.notification.mail.*` (credential `secret://`, xem
`docs/archive/notification-status.md`), chưa bật thì QUEUED rõ trạng thái
(API `GET/POST /api/notifications/emails`).
Insert variable trong panel email từ data contract + caseInstanceId/
initiator/outcome. Approval routing Assignee type
User/Group/Expression/Decision/Initiator (expression/decision/initiator
ghi assignee expression chuẩn; case start seed biến `initiator`).
Automation preset Generate document / Search duplicate / Update
variables chạy qua cùng delegate, set generatedDocument/
duplicateCount/duplicateFound/biến đích.

P3: Approval link token hash SHA-256, hết hạn, dùng một lần
(`POST /api/notifications/approval-links`, action public approve/reject
complete task outcome, dùng lại/hết hạn 410). Case task Wait for child
case (blocking) + Data in/out mapping; test cha chờ con complete và
mappingOut truyền dữ liệu về.

Verify: vitest 211/211, tsc + build PASS; mvn 250 run / 0 fail /
3 skipped broker gate (LifecycleAutomationTest 7/7). Browser Chromium
thật evidence `128-lifecycle-p2-presets.png`,
`129-lifecycle-p2-email.png`, `130-lifecycle-p23-xml.png`,
`131-lifecycle-p23-deploy.png`, 0 pageerror; API email test QUEUED +
template render đúng. Partial: SMTP chưa cấu hình thật trong sandbox
(queue), decision routing cần Decision task trước gán `routingAssignee`,
approval link chưa gắn attachment.
