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
