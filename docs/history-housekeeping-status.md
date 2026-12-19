# History / decision audit / housekeeping — batch D (2026-12-19)

Gap nguồn: `audit-event-gap-demo-2026-12-19.md` mục historic
activity/plan-item, DMN decision audit, housekeeping/retention,
report domain-event trend. Provenance: history tab + decisions
(DMN auditdata) [bundle]; history level theo model + housekeeping
xoá instance hoàn thành kèm audit/document/comment/index, cron mặc
định 365 ngày [docs]. Backend only, chưa có UI.

## Đã làm

- **Historic activity/plan-item/variables** (Work gate access-forms,
  tenant khác = 404, instance đang chạy qua ABAC view như Work list,
  phân trang start/size):
  `GET /api/work/process-instances/{id}/history/activities`,
  `.../history/variables`,
  `GET /api/work/case-instances/{id}/history/plan-items`,
  `.../history/variables`. Đọc thẳng Flowable history service.
  Variable secret-looking key bị mask.
- **History level theo model**: bảng `history_level_config` +
  `GET/PUT /api/design/history-level-configs/{bpmn|cmmn}/{key}`
  (Design read / modeling-write). Engine OSS hỗ trợ thật:
  `HistoryEngineConfig` bật `enableProcessDefinitionHistoryLevel` +
  `enableCaseDefinitionHistoryLevel` + DMN history; khi deploy,
  config được overlay thành extension element `historyLevel` trên
  BPMN process / CMMN casePlanModel (stored XML không đổi). Không
  config = engine default `audit`. Áp dụng từ lần deploy kế tiếp.
- **DMN decision audit**: bảng `decision_audit` (V18). Ghi khi
  decisionService evaluate (từng step, kèm scope case/process/task
  từ BPMN/CMMN decision task hoặc body evaluate) và direct DMN
  evaluate; inputs/outputs/results redact secret key + cap size;
  ghi lỗi không làm fail decision. Đọc:
  `GET /api/work/decisions?processInstanceId=&caseInstanceId=&decisionKey=`
  + `GET /api/work/decisions/{id}`. Row native engine (business-rule/
  decision task, có instanceId) merge từ DMN historic table với
  `source=engine` + `auditData` nguyên văn; row engine không
  instance bị loại để tránh trùng với row tự ghi.
- **Housekeeping** (Hub gate access-hub/admin, không bypass rỗng):
  `GET /api/hub/housekeeping` (config + Quickwit retention status +
  lastRun + eligible preview), `GET/PUT .../config`
  (retentionDays mặc định 365, scheduleEnabled), `POST .../run`
  `{dryRun (mặc định true), retentionDays?}`, `GET .../runs`,
  `GET .../runs/{id}` (monitor: status/counts/truncated/error).
  Run thật xoá instance hoàn thành quá hạn theo tenant kèm scoped
  unified-audit (+outbox), document (rows+bytes, scope folder),
  comment, search index rows, decision_audit, engine historic
  decision, rồi historic instance. Audit gốc không bao giờ bị xoá
  riêng lẻ — chỉ khi instance của nó bị housekeeping theo policy.
  Cap 500 process + 500 case/run, `truncated` khi còn dư; chạy
  đồng thời cùng tenant = 409. Cron `spike.housekeeping.cron`
  (mặc định 03:00) chỉ chạy khi `spike.housekeeping.schedule-enabled`
  (mặc định false) VÀ per-tenant scheduleEnabled.
- **Domain-event trend**: `GET /api/hub/domain-events/trend?days=&category=&action=`
  — exact từ PostgreSQL/H2 trên unified_audit: series
  ngày×category×action + byDay/byCategory/byAction. Aggregation cũ
  `/api/audit/aggregations` (byDay/byAction/byOutcome qua Quickwit +
  fallback) giữ nguyên; endpoint này bổ sung chiều category.

Migration `V18__history_decision_housekeeping.sql` (decision_audit,
housekeeping_config, housekeeping_run, history_level_config),
H2+Postgres, `timestamp(6) with time zone` cho Instant. Chưa
validate trên Postgres thật (cùng nợ V3–V17).

## Partial thật

- ABAC cho instance đã hoàn thành: chỉ tenant + Work gate (không còn
  runtime resource context); instance đang chạy có ABAC view check.
- Decision audit: simulation/test-model DMN evaluate không ghi
  (chủ đích, tránh bẩn audit); engine row merge total khi không
  scope là total của cửa sổ fetch, scoped thì exact trong scope.
- Housekeeping: Quickwit projection không xoá trực tiếp từng doc —
  row audit đã xoá rời index ở lần rebuild kế tiếp; retention split
  Quickwit là setting riêng (đã báo trong status). Document chỉ xoá
  theo scope_id/process_instance_id; form file không gắn scope
  instance không bị đụng. SLA/event/data-object silo rows ngoài
  unified_audit không xoá kèm (chưa có scope instance thống nhất).
- History level: model deploy ngoài modeling runtime (seed/sample/
  app package) không qua overlay; CMMN/BPMN authored extension
  historyLevel bị config ghi đè khi có config.

## Test evidence

- `HistoryHousekeepingBackendTest` 4/4 PASS: activity/plan-item/
  variables + tenant 404 + pagination; decision audit ghi+đọc+
  redact+tenant isolation; history level instance áp tại deploy
  (historic instance có, activity 0); housekeeping config/dry-run/
  run/monitor + xoá kèm audit/document/comment/index/decision +
  tenant khác nguyên vẹn + trend + Hub gate 403.
- Regression: `ModelTypesBatch2Test` + `HubBackendTest` 8/8 PASS.
- Maven cần JDK ở `~/.local/tools` (sandbox thiếu cacerts hệ thống).
