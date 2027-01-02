# Design Shell v1 — trạng thái

Ngày: 15/12/2026. Branch `dev`. PRD: `docs/design-shell-prd.md`.
Tên sản phẩm trung tính: **Orchestrate Studio** (clean-room, không asset/text
của nhà cung cấp nào).

## Done
- Backend module `design`: registry workspace/app/model versioned, tenant
  isolation (tenant khác: list rỗng, get 404, không gắn model vào
  workspace/app của tenant khác), API `/api/design/workspaces|apps|models`
  (list/create/get, POST cùng key = version mới, lọc workspaceKey/appKey/
  type/q). Seed tenant default: workspace `default`, app `loanApp`, 12 model
  tham chiếu definition hiện có (form loanApplication/loanProcessOverview/
  loanCaseOverview, page slaDefinitionsPage, service customerService,
  dictionary customerDictionary, data object customer, master data
  businessTypes, SLA loanApplicationSLA) + bpmn customerOnboarding / cmmn
  customerCase / dmn riskDecision dạng metadata kèm XML seed của dự án.
  API cũ không đổi.
- Frontend: top navigation Design | Work, identity bar giữ nguyên. Design:
  workspace/app selector, model list chung + tìm kiếm + lọc theo type, tạo
  model mới theo type (form/page/service/sla tạo kèm definition tối thiểu ở
  module gốc; lỗi quyền hiện cảnh báo, model vẫn được tạo), properties panel
  thống nhất (key/name/type/version/updated/workspace/app/refKey/tenant).
  Click model mở editor nhúng trong shell: form/page builder hiện có (mở
  đúng key của model), Service Registry detail/edit/test, Data
  Dictionary/Object/Master Data, SLA panel. bpmn/cmmn/dmn/channel mở
  placeholder ghi rõ chưa có visual editor + xem XML/JSON seed.
  Logs & metrics + Import OpenAPI giữ trong Design (view phụ). Work giữ
  nguyên WorkPanel.
- Kiểm chứng: `mvn test` 146/146 (gồm DesignHttpTest 4 test: seed, lọc
  type/q, versioning + type lạ 400, tenant isolation), vitest 68/68 (gồm
  design.test.ts 3 test), `tsc --noEmit` sạch, `npm build` pass, browser
  thật Chromium headless 11 PASS / 0 FAIL, evidence
  `docs/evidence-design/01..06` (PNG local, snapshot push không đẩy PNG).
  Stack đã dừng, port sạch.

## Partial / chưa làm
- Chưa có visual editor BPMN/CMMN/DMN/channel (placeholder + XML seed).
- Panel Data Dictionary/Object/Master Data/SLA mở ở mức panel chung của
  module (chưa deep-link chọn đúng definition theo refKey như form/page/
  service).
- Chưa export/deploy gói app, chưa quyền theo workspace (identity vẫn
  stand-in), chưa khóa sửa đồng thời/diff version/where-used.
- Tạo model SLA cần group quyền SLA ở identity bar; thiếu quyền thì chỉ tạo
  metadata + cảnh báo.

## Page Builder block layout (15/12/2026, branch dev)
- Page schema mở rộng tương thích ngược: page cũ một datatable vẫn chạy;
  page mới gồm nhiều block xếp lưới 12 cột (span/offset): heading, text,
  kpi (count/sum/avg), chart (bar/line/pie), datatable, list, detail
  (scope case/process), filterBar (lọc toàn trang).
- Builder: palette block kéo/bấm thêm, canvas kéo-thả sắp xếp trên lưới nét
  đứt, resize span nhanh 12/6/4/3 + span/offset số, nhân bản/xoá, panel
  thuộc tính block (label, polling từng block, chart type/label/value field,
  KPI aggregate, datasource block), preview desktop/tablet/mobile + VI/EN,
  validate/deploy version như cũ. Favorite ★, xuất/nhập cấu hình JSON.
- Datasource block mới: dataObject, query (dataObject/processVariables),
  tasks, cases, processes — backend resolve qua /api/pages/{key}/data
  ?componentId=, tenant isolation giữ nguyên. Validator: span/offset,
  chartType, KPI aggregate, favorite/scopeType.
- Seed: `operationsDashboard` (heading + 3 KPI + chart + task list +
  datatable, favorite) và `loanCasePage` (scopeType case, detail biến case
  + task list, scopeFormKey loanCaseOverview).
- Kiểm chứng: mvn 150/150 (PageBlockTest 4 mới), vitest 72/72 (+4 block),
  build pass, browser Chromium thật 7 PASS / 0 FAIL, evidence
  `docs/evidence-design/07..11` (PNG local).
- Partial: detail block cần scopeId truyền từ Work để hiện biến thật
  (preview builder hiện hướng dẫn); form scope chưa nhúng trực tiếp trong
  page; chart tự vẽ SVG/CSS nhẹ, chưa thư viện chart; favorite là cờ trên
  definition, chưa danh sách favorite theo user.

## UI gọn chữ, icon toolbar (15/12/2026, branch dev)
- Tham khảo Retool/Appsmith/Jotform/Figma-like toolbar, nguyên tắc tại
  `docs/ui-ux-notes.md` (clean-room).
- Xóa đoạn giải thích dài/API trong Design shell, form/page builder, Work;
  hint chuyển vào tooltip icon `?` (`Hint`), hành động phụ thành icon
  button có tooltip + aria-label (`IconBtn`, @ant-design/icons 6.3.4).
- Model list icon theo type, properties panel thu gọn `<details>`,
  palette bỏ mã type, top bar thiết bị/undo/redo/đóng dạng icon,
  nút chính giữ chữ ngắn (Deploy/Validate/Start).
- Kiểm chứng: vitest 72/72, tsc sạch, build pass, browser Chromium thật
  9 PASS / 0 FAIL, evidence `docs/evidence-design/12..15` (PNG local).
  Stack đã dừng, port sạch.

## Canvas rộng + toggle Kéo-thả/JSON (15/12/2026)

- Chẩn đoán canvas hẹp: `.app` bó 1440px, cột model list Design ~380px,
  palette 240 + properties 340, padding stage/paper — giấy chỉ ~658px ở
  viewport 1680.
- Sửa: app nới 1920px; mở form/page editor tự thu cột model list còn rail
  44px; palette/properties gọn 216/300 và thu gọn được thành rail; giấy
  desktop dùng hết chiều rộng còn lại, tối đa 1400px; zoom Fit/50/75/100/125%
  (device tablet/mobile giữ đúng 768/390 trước zoom). Page builder canvas
  block cũng giấy + zoom/collapse tương tự.
- Toggle Kéo-thả | JSON dạng segmented icon+label đưa lên toolbar trên của
  form builder (bỏ tab rời cũ); page builder thêm JSON mode cùng toggle
  trên hàng Blocks, sửa JSON áp trực tiếp, lỗi giữ preview bản hợp lệ.
- Kiểm chứng: vitest 72/72, tsc sạch, build pass, browser Chromium +
  backend thật viewport 1680: giấy form 658 -> 1000px mặc định, thu gọn
  hai panel 1400px, zoom 50% 700px, giấy page 1400px, 0 pageerror.
  Screenshot `docs/evidence-design/16-19` (PNG local).

## Palette lưới icon + canvas tối giản (15/12/2026)

- Palette form builder: 6 nhóm collapsible (Nhập liệu/Lựa chọn/Hiển thị/
  Container/Dữ liệu/Hành động), mỗi component ô lưới 3 cột icon antd trên
  + text ngắn vi/en dưới (tên đầy đủ ở tooltip), hover/kéo rõ, tìm kiếm
  không dấu giữ nguyên (đang tìm thì nhóm tự mở). Panel trái 252px vừa
  lưới, thu gọn rail 44px giữ nguyên.
- Page builder cùng pattern: palette block 8 ô lưới icon+text ngắn,
  palette cột lưới 3 cột.
- Canvas tối giản như ảnh mẫu: component chỉ label + control mock như form
  thật, bỏ badge mã type/variable/điều kiện/repeat/span trên component
  (chi tiết ở Field Settings khi click, tooltip giữ type/variable).
  Giữ outline chọn, toolbar nổi icon khi chọn/hover, resize handle,
  lưới nét đứt. Page block/cột tương tự.
- Kiểm chứng: vitest 73/73, tsc sạch, build pass, browser Chromium +
  backend thật 13 PASS / 0 FAIL (grid 3 cột, 58 tile, 6 nhóm, gập nhóm,
  search "chu ky", kéo palette->canvas 16->17, click mở Field Settings,
  page block/cột tile, 0 pageerror). Screenshot
  `docs/evidence-design/20-23` (PNG local). Stack đã dừng, port sạch.

## Toolbar review + 1 text label (15/12/2026 tối)
- Review 6 điểm trong `docs/ui-ux-notes.md`: gear Form/Page Settings mở
  drawer phải (panel phải chỉ Field Settings), icon mắt toggle
  edit/preview toàn canvas, gộp button trùng (bỏ hàng header Form +
  Chạy/Builder/Page + VI/EN và hàng Preview dưới builder; page builder có
  topbar như form, Validate/Deploy lên toolbar), status chấm tròn
  xanh/vàng/đỏ + tooltip, header một thanh brand/Design/Work/identity
  cao 36px thẳng hàng.
- Ngôn ngữ builder: tạm bỏ chọn VI/EN, label/placeholder/tooltip/mô tả
  nhập 1 text ghi cả vi/en, đọc label cũ ưu tiên vi. UI Dictionary chỉ
  là kế hoạch trong ui-ux-notes, chưa triển khai.
- Kiểm chứng: vitest 74/74, tsc sạch, build pass, browser thật 15 PASS /
  0 FAIL, evidence `docs/evidence-design/24..30`. Stack dừng, port sạch.

## Backlog P1 form/page editor (15/12/2026 tối)
- Tab model mở nhiều: editor giữ mounted (ẩn) nên chuyển tab không mất
  bản sửa chưa deploy; icon type + chấm xanh/vàng dirty; đóng tab dirty
  có confirm.
- Breadcrumb Workspaces/workspace/app/model + Overview/Models/Editing
  click điều hướng; Overview đếm model theo type.
- Quick search Ctrl+K (nút Quick Search): tìm model (Enter mở tab),
  component palette (thêm vào form đang mở), property (lọc panel phải
  hoặc mở Form Settings); mũi tên + Enter + Esc, tìm không dấu.
- Outcome editor đầy đủ: visibleWhen/enabledWhen (condition editor),
  optionalOutcomeFormKey, navigationUrl, styleClass, ignorePayload,
  ignoreValidation, primary. Runtime Work ẩn/disabled theo điều kiện,
  gắn style class, ignorePayload gửi payload rỗng, navigation sau submit
  thành công; server validator kiểm tra field và từ chối submit outcome
  không khả dụng (outcomeNotAvailable), ignorePayload bỏ biến đã lưu.
  Outcome cũ tương thích ngược. Partial: optional outcome form mới lưu
  key + gắn data attribute, chưa mở form phụ trong Work.
- Kiểm chứng: mvn 153/153 (FormOutcomeEditorTest 3 mới), vitest 75/75,
  tsc sạch, build pass, browser Chromium + backend thật: breadcrumb/tab
  hiện, Ctrl+K mở Customer Case thành tab thứ 2, outcome editor đủ field,
  0 pageerror. Evidence `docs/evidence-design/34..37` (PNG local).
  Stack đã dừng, port sạch.

## Tích hợp Channel/Event vào dev (16/12/2026)
- Olivia chốt ưu tiên tích hợp `channel-event` (`8cd0914`, gồm broker thật
  Kafka/Rabbit/JMS enable flags mặc định off) vào `dev` (`0b45aae` P1
  tab/breadcrumb/Ctrl+K/outcome); chưa làm BPMN/CMMN/DMN editor.
- Backend: module `eventregistry` + seed BPMN/CMMN + test đưa nguyên vào
  dev; `pom.xml`/`application.properties` ghép (identity groups
  `access-events`/`access-channels`, broker flags
  `spike.eventregistry.kafka|rabbit|jms.enabled=false` mặc định);
  form domain/validator giữ actionButton kind `event`
  (channelKey/eventKey) mà không mất outcome editor P1 của dev.
- Design registry: model type `event` thêm cạnh `channel`
  (`ModelTypes.java`, `api/design.ts`, tổng 12 type); seed model
  event loanApproved/loanDisbursed/orderPlaced + channel
  loanInternalInbound/loanInternalOutbound/orderWebhookInbound vào
  workspace `default`/app `loanApp` (seed idempotent từng model nên DB cũ
  cũng có thêm); tạo model event/channel kèm definition tối thiểu ở
  module gốc như form/page/service/sla.
- Frontend: bỏ tab Event & Channel kiểu cũ, `EventRegistryPanel` nhúng
  shell làm editor model event/channel, mở đúng tab + definition theo
  refKey; tab model/breadcrumb/Ctrl+K/Overview dùng chung, chấm dirty theo
  draft editor; identity mặc định bổ sung access-events/access-channels
  (identity đã lưu trong localStorage của olivia được bổ sung groups).
  Xung đột App/FormBuilder/schema/styles giải giữ UI dev mới nhất (icon
  toolbar, palette lưới, canvas rộng, gear/mắt/status dot, label 1 text);
  FormBuilder thêm editor action kind `event`, runtime publish qua
  `/api/event-registry/runtime/publish`.
- Panel event/channel áp chuẩn icon gọn chữ (`docs/ui-ux-notes.md`): tab
  icon+chữ ngắn, hint vào tooltip `?`, LocaleSelect combobox, refresh/tạo
  mới/xóa dòng dạng icon button tooltip+aria-label, nút chính Deploy/
  Validate/Publish giữ chữ ngắn kèm icon, bỏ đoạn giải thích dài.
- Kiểm chứng: mvn 177 run / 174 pass / 3 skipped (2 Kafka embedded gate
  `-Dspike.broker.kafka.test=true` BLOCKED sandbox, 1 Rabbit Testcontainers
  skip không Docker; JMS embedded pass thật), vitest 83/83, tsc sạch,
  build pass, browser Chromium thật + backend 18082/frontend 15173
  9 PASS / 0 FAIL (model list filter event/channel seed, mở event editor
  đúng loanApproved, Ctrl+K mở channel loanInternalInbound, tab
  event+channel cùng mở, tạo event model từ Design kèm definition,
  publish internal RECEIVED + audit, 0 pageerror), evidence
  `docs/evidence-design/38..41` (PNG local). Stack đã dừng, port sạch.
- Partial giữ nguyên từ channel-event: mapping panel chưa gắn BPMN/CMMN
  editor, chưa đóng gói app package/Hub ops, EVT-06/07 chưa làm, Kafka/
  Rabbit + outbound webhook mạng thật chờ máy Olivia/CI. Branch
  `channel-event` giữ làm tham chiếu; không đụng main/form.

## DMN + BPMN editor đợt đầu (2026-12-16)

- Placeholder bpmn/dmn thay bằng editor thật: DMN decision table antd
  (hit policy 7 loại, validate/deploy/evaluate), BPMN canvas diagram-js
  MIT không watermark (palette nhóm, properties tooltip, reference
  form/SLA/service/event/data, validate/deploy/start). Backend module
  `modeling` versioned tenant; seed `loanDecision`/`loanApproval`.
  Chi tiết + partial: `docs/archive/modeling-status.md`.
- Kiểm chứng: mvn 183 run/180 pass/3 skipped, vitest 95/95, build pass,
  browser thật 8 PASS/0 FAIL, evidence `docs/evidence-design/42..45`.
  CMMN vẫn placeholder.

## BPMN mở rộng (2026-12-16)

- Subprocess/pool/lane/message/script/DMN task/call activity + token
  simulation trong BPMN editor. Chi tiết: `docs/archive/modeling-status.md`.
- Kiểm chứng: mvn 185 run/182 pass/3 skipped, vitest 100/100, build
  pass, browser thật PASS evidence `docs/evidence-design/46..48`.
  CMMN vẫn placeholder.

## Cập nhật 17/12/2026 — Workspace App mounting

- Design app cấu hình được thành Workspace App (drawer từ nút icon
  cạnh app package/Overview): enabled/url/icon/theme/order/users/
  groups + page mount. Work có menu Workspace App → page, hash route,
  favorite/homepage theo user. Chi tiết + partial:
  `docs/archive/workspace-app-status.md`.

## Cập nhật 17/12/2026 — Design Home tập trung (hướng A) + Ctrl+K

- Bỏ panel trái luôn hiện: Home icon button (Workspace, Organization,
  Identity, Logs, Import OpenAPI, Tìm nhanh) + Gần đây (localStorage
  theo tenant/user, fallback model mới sửa). Luồng Home → Workspace/
  Application → App (danh sách model, +Model, scroll riêng) → Editor
  (multi-model tabs giữ mounted ẩn ngoài màn hình editor, breadcrumb
  quay lại). Utility là màn hình riêng, breadcrumb về Home. Dropdown
  Design trên topbar giữ nguyên.
- Ctrl+K tìm phần/workspace/application/model mọi app (+ component/
  property khi sửa form/page), ↑↓ Enter Esc.
- Bỏ: màn hình Overview đếm model theo loại (số lượng vẫn ở filter
  loại model), select workspace/app trong panel model (thay bằng màn
  hình Workspace/Application), rail thu gọn danh sách model.
- Kiểm chứng: vitest 312/312, build OK, browser Chromium 17/17 PASS
  pageerror 0, evidence `docs/evidence-design-home/` (PNG local).
- Partial: Gần đây chỉ localStorage (chưa API theo user phía server);
  permission ẩn/hiện tile như dropdown cũ (panel tự xử lý 403).
