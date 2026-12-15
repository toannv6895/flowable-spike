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
