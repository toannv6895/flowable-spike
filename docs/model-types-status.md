# Model types đợt 1 — action / query / security / sequence (backend + frontend)

Ngày: 2026-12-18. Phạm vi: backend + frontend + verify + push. File cũ `model-types-1-status.md` nay là pointer sang file này. Clean-room:
schema/hành vi theo demo observed trong research, không sao chép
text/asset proprietary. Không dùng cookie, không push, không redeploy.

## Đã làm (done)

### Flyway V8 (`V8__model_types_1.sql`)
- `action_definition`, `query_definition`: versioned + soft-delete,
  `content_json` giữ nguyên shape demo (unknown field round-trip),
  unique `(tenant_id, key, version)`.
- `design_security_policy` += `name`, `permission_mappings_json`,
  `validate_read/write/delete_in_parent`, `deleted`.
- `design_sequence` += `max_value`, `cycle`, `format_prefix`,
  `format_digits`, `deleted`.
- Security/sequence tái dùng registry cũ, không bảng trùng.

### Authoring API (pattern document/template, Design gate, tenant khác 404)
- `GET/PUT/DELETE /api/platform-api/action-models[/{key}]`
- `GET/PUT/DELETE /api/platform-api/query-models[/{key}]`
- `GET/PUT/DELETE /api/platform-api/security-models[/{key}]`
- `GET/PUT/DELETE /api/platform-api/sequence-models[/{key}]`
- List `{items:[...]}`; deploy versioned; delete 204, đang được model
  khác tham chiếu → 409 `DESIGN_MODEL_IN_USE` (reference scan textual
  trên design/modeling/form/page latest content).
- Legacy `/api/design/security-policies`, `/api/design/sequences`
  (+`/evaluate`, `/{key}/next`) giữ nguyên, mở rộng field mới.
- `ModelTypes` registry: thêm `action/query/security/sequence` (18 type).
  Seed registry workspace `default`/app `loanApp`:
  `createLoanCaseAction`, `cancelCaseAction`, `loanCaseQuery`,
  `defaultSecurityPolicy`, `caseSequence` (seed xoá không resurrect).

### Sequence runtime
- `POST /api/platform-api/sequence-models/{key}/next` (+ legacy)
  trả `formattedValue/formattedValues` (prefix + zero-pad digits),
  giữ `value/values/nextValue`.
- `max` + `cycle`: hết max không cycle → 422
  `DESIGN_SEQUENCE_EXHAUSTED` (counter không đổi); cycle wrap về start.
- Redefine giữ counter; chỉ reset khi `currentValue`/`reset:true`.
- CMMN start đọc `casesequence:{key}` / `sequenceKey` +
  `casesequencevariablename` / `sequenceVariable`: allocate formatted,
  set biến, set `businessKey` nếu caller không truyền. Sequence chưa
  định nghĩa → 422 `DESIGN_SEQUENCE_UNDEFINED` (fail-closed, trước
  deploy side effect). Pessimistic lock giữ nguyên (concurrency-safe).
- App package snapshot chỉ chứa definition; manifest `notes` ghi rõ
  counter là runtime state, rollback không rewind giá trị đã cấp.

### Security runtime
- Catalog 61 quyền: `case.*` 20, `process.*` 20, `task.*` 21 ×
  relation `owner/assignee/candidate/participant/watcher`.
  `permissionMappings` normalize đủ 5 relation; unknown
  permission/relation/duplicate → 400.
- Absent field khi save giữ giá trị version trước (CMMN editor sync
  `{key,rules}` không wipe matrix); explicit empty/null mới clear.
- Evaluate: undefined/deleted → 422; ABAC deny thắng; policy có matrix
  + action map được fine key → **matrix quyết định** (legacy
  groups/targets không mở quyền matrix deny); không matrix → legacy
  fallback như cũ. Fine key thiếu trong matrix → deny.
- 3 cờ `validate{Read,Write,Delete}PermissionInParent` [inferred từ
  tên cờ + schema observed]: sau khi pass trên instance con, phải pass
  quyền tương ứng trên parent (task→case/process) nếu có parent context.
- Work enforce điểm chính theo fine key: task list/detail `task.view`,
  claim `task.claim`, comment view/create, document view/create,
  complete `task.complete`, abandon `task.delete`,
  unclaim/delegate/reassign `task.change-assignee`, còn lại `task.edit`,
  subtask `task.edit`, watcher identitylink create/delete; case/process
  list `case.view`/`process.view`. Task detail trả `permissions[]`.
- Seed `defaultSecurityPolicy`: full 61-permission default matrix,
  không legacy groups (start không bị chặn).
- `POST /api/design/security-policies/evaluate` nhận thêm optional
  `permission` (fine key) và `resource.parent`.

### Action runtime
- Bot registry thật: `cmmn-start-case-instance-bot`
  (`signalName` = case definition key, `form:{key}`, variables từ
  execute payload; security/sequence của case chạy trong CMMN start),
  `cmmn-cancel-case-bot` (terminate scope case).
- `bpmn-inject-dynamic-subprocess-bot` + custom bot chưa handler:
  deploy được, execute → 422 `ACTION_BOT_UNSUPPORTED` (không fake).
  View có `supported` boolean.
- `GET /api/work/actions?scopeType=&scopeId=&definitionKey=&state=&channel=`
  menu khả dụng theo scopeType/global, channel (`menu|quick-menu`),
  `mappedTypes`, `mappedStates`, `permissionGroups`,
  `permissionUserIdentityLinkTypes` (empty list = áp dụng tất cả).
- `POST /api/platform-api/action-models/{key}/execute`
  body `{scopeType,scopeId,variables,formValues}` (alias
  `caseInstanceId/processInstanceId/taskId`; `formValues` thắng khi
  trùng key). Enforce lại availability: permission fail → 403
  `ACTION_FORBIDDEN`, scope/state/channel fail → 422
  `ACTION_NOT_APPLICABLE`.
- Form backend: component type `work-action` (tổng 60 type) +
  FormAction kind `action`/`work-action`, validate cần `actionKey`
  hoặc `actiondefinitionkey:{key}`.

### Query runtime
- `POST /api/search/query-case-instances/query/{key}` và
  `POST /api/search/query-work-instances/query/{key}` khớp datatable
  mẫu; body `{parameters:{...},page,perPage,sorts:[{field,order}]}`,
  response `{data,total,page,perPage,warnings}`.
- Mini-renderer whitelist cho `templateFilter` (KHÔNG eval Freemarker
  tự do): `<#if>/<#elseif>/<#else>`, `?has_content`, `??`,
  `==`/`!=` literal, `!`/`&&`/`||`/ngoặc, `${param}`,
  `?json_string`/`?string`/`?c`, `${param!"default"}`. Ngoài subset →
  422 `QUERY_TEMPLATE_UNSUPPORTED` (validate ngay deploy).
- Bool-query evaluator subset trên dữ liệu Work local (running +
  historic): `bool` must/filter/must_not/should/minimum_should_match,
  `term/terms/exists/wildcard/match/match_all`, `nested` path
  `variables` (name/textValue/textValueKeyword/booleanValue/longValue/
  integerValue/doubleValue/dateValue). Ngoài subset → 422
  `QUERY_CLAUSE_UNSUPPORTED`.
- Parameters validate mandatory/type (`string|long|integer|double|
  boolean|date`) → 400 `QUERY_PARAMETER_INVALID`; parameter lạ/thiếu
  khai báo → warning, không fail. Row bị security policy chặn
  `case.view`/`process.view` bị loại trước count/paging.
- Seed `loanCaseQuery` (template tự viết theo shape observed).

### App package
- Snapshot/deploy đủ 4 type; thứ tự deploy:
  dataDictionary → dataObject → masterData → service → sla → event →
  channel → **security → sequence → query → action** → form →
  document → template → page → dmn → bpmn → cmmn.

## Verify (số thật, 2026-12-18)
- `ModelTypesBatchTest` **7/7 PASS**: sequence format/cycle/exhausted/
  tenant 404/seed revive; CMMN allocate + businessKey + undefined 422
  + delete-referenced 409; security matrix/parent flag/legacy fallback/
  mixed không mở quyền/seed đủ 61; Work enforce (detail permissions,
  comment/document, inbox hiding, claim); action start/cancel/menu/
  permission 403/unsupported 422/form work-action; query chạy thật
  active/completed/businessStatus/customerName/urgencyFlag + 400/422;
  package order + rollback không rewind counter.
- Regression **57/57 PASS**: DesignMustBatch 6, DesignHttp 5,
  WorkTasksDepth 1, AbacAuditSessionVault 5, FormActionComponents 9,
  FormBackendBatch 7, FormWorkPage 10, DocumentModelApi 3,
  TemplateGenerate 4, ContentItemApi 7.
- Modeling regression **28/28 PASS**: ModelingBatchHttp 7,
  ModelingHttp 21.
- Lưu ý môi trường: sandbox thiếu Java cacerts nên Maven online cần
  truststore dựng từ system CA bundle (`/tmp/truststore.jks`) để tải
  surefire dep; không liên quan code.

## Partial / BLOCKED (ghi thẳng)
- Frontend: xem mục Frontend bên dưới (done core, partial ghi rõ).
- Action inject-subprocess + custom bot: chưa handler, execute 422.
- Action `mappedSubTypes/mappedSubStates`: lưu/validate, chưa evaluate.
- Query: chưa ES/OpenSearch index; evaluate in-memory trên Work local,
  scan cap 5000 row; template/clause chỉ subset whitelist;
  `sortParameters` trong model mới lưu, chưa dùng để sort.
- Security matrix enforce ở Work/modeling điểm chính, chưa đủ mọi
  endpoint cho cả 61 quyền; `start/approve/admin` không matrix-governed
  (không có fine key tương ứng). Parent-flag semantics là inferred,
  chưa observed runtime demo.
- Sequence mới gắn CMMN start, chưa BPMN start (demo mẫu là CMMN).
- Reference scan textual (quoted key) — có thể false positive/negative
  so với reference graph thật.
- Flyway V8 chưa validate trên PostgreSQL thật (nợ vận hành như V3–V7).
- Không dùng cookie nên không verify thêm demo runtime trong batch này;
  không push, không redeploy AWS.

## Lưu ý cho frontend child
- Model type key: `action`, `query`, `security`, `sequence`.
- Seed key: `createLoanCaseAction`, `cancelCaseAction`,
  `loanCaseQuery`, `defaultSecurityPolicy`, `caseSequence`.
- Authoring PUT body = content shape demo trực tiếp; response flattened
  fields + `content` verbatim (+ `usageCount`, `version`, `updatedAt`;
  action thêm `supported`). Security response có `permissionMappings`
  + 3 cờ parent + legacy fields. Sequence response có cả model fields
  (`start/increment/max/cycle/format{digits,prefix}`) lẫn legacy
  (`startValue/incrementBy/...`) + `currentValue`.
- Action menu: `GET /api/work/actions?scopeType=cmmn&scopeId={id}&channel=quick-menu`
  → `{items:[actionView]}`; view có `form`, `ignoreConfirmationMessage`,
  `supported`, `content`. Nếu action có `form.key`: mở form trước,
  gửi values vào `formValues` khi execute; nếu
  `ignoreConfirmationMessage=false`: confirm trước execute.
- Action execute: `POST /api/platform-api/action-models/{key}/execute`
  `{scopeType,scopeId,variables,formValues}` → bot result +
  `actionKey/botKey/executed:true` (start bot trả `caseInstanceId`).
- Query execute: body `{parameters,page,perPage,sorts}` →
  `{data,total,page,perPage,warnings}` (`data` khớp datatable mẫu).
- Sequence next: `POST /api/platform-api/sequence-models/{key}/next`
  `{count?}` → `formattedValue/formattedValues`.
- Work task detail thêm `permissions:["task.view",...]`.
- Form schema backend đã nhận component `type:"work-action"` với
  `actionKey` hoặc `actiondefinitionkey:{id,key}`, và FormAction
  `kind:"action"`/`"work-action"` với `actionKey`.
- CMMN content backend nhận `caseProps.sequenceKey` +
  `caseProps.sequenceVariable`, đồng thời observed
  `casesequence:{key}` + `casesequencevariablename`; frontend nên ghi
  local fields rõ ràng, giữ round-trip khi import observed shape.


## Frontend (done, 2026-12-18)

Provenance: schema/API [observed-demo 2026-12-18 qua research];
editor UI + Work menu placement [inferred/own-decision] theo pattern
document/template, ít chữ icon/button, không UUID thô.

- Design: 4 type trong `MODEL_TYPES`/DesignShell (icon, filter,
  Ctrl+K, tạo mới seed definition gốc), editor riêng từng type
  (`components/modeltypes/`): action (botKey, signalName, form
  picker, scopeType/channels/mappedTypes/mappedStates/
  permissionGroups/identityLinkTypes, ignoreConfirmationMessage,
  icon, global), query (sourceIndex, parameters type/mandatory,
  templateFilter textarea, sortParameters, Chạy thử), security
  (ma trận 61 quyền × 5 vai trò theo nhóm case/process/task, chọn
  cả cột, 3 cờ parent), sequence (start/increment/max/cycle/format
  prefix/digits, preview formatted, cấp số tiếp). Save-all đăng ký
  như document/template; xoá confirm + hiện lỗi 409 nguyên văn.
  **Không có lock** (pattern document/template hiện tại cũng không có).
- Work: menu/quick-menu theo scope (`GET /api/work/actions`) ở Work
  header (global, ẩn action gắn scopeType), case detail
  (CaseViewPanel), scope detail, task detail; execute confirm khi
  `ignoreConfirmationMessage=false`, mở form trước khi
  `action.form.key` và gửi `formValues`.
- Form/page: component `work-action` (palette nhóm Hành động,
  builder props chọn action theo key/tên qua datalist, renderer
  chạy action theo `actionKey`/`actiondefinitionkey.key`);
  datatable datasource `queryModel` POST query endpoint (page
  0-based backend được quy đổi ở client). Contract chạm tối thiểu:
  backend page validator nhận datasource `queryModel` + bắt buộc
  `queryKey` (`DatasourceTypes.QUERY_MODEL`).
- CMMN editor: `caseProps.sequenceVariable` (model/XML round-trip
  qua `CMMN_CASE_PROP_FIELDS` + field cạnh Sequence).
- `api/design.ts` + `components/modeltypes/{api,logic}.ts` khớp
  response flattened/content verbatim.

### Verify frontend (số thật, 2026-12-18)
- vitest **384/384 PASS** (37 file; thêm logic.test 5, palette
  62 type, MODEL_TYPES 18). Build vite PASS. `tsc --noEmit` còn
  **9 lỗi có sẵn** (DashboardsPanel 1, WorkPanel unused 7,
  pageBuilder 1), không thêm lỗi mới.
- Backend regression targeted: `ModelTypesBatchTest` 7/7,
  `FormScopeTest` 9/9 PASS.
- Browser Chromium thật (`docs/evidence-model-types-1/`, script
  `model-types-check.mjs`, 9 screenshot PNG giữ local): tạo/sửa/lưu
  4 type trong Design, security matrix sửa+lưu kiểm chứng API,
  sequence preview, Ctrl+K, Work action menu mở form + tạo case
  thật, cancel quick-menu execute, query datatable hiện dòng,
  work-action component, mobile 390 overflow 0, pageerror 0.

### Push kèm batch song song (không phải model types)
Fix no-form scope-form (5 file: `FormScopeService`, `FormScopeTest`,
`WorkPanel`, `formspike/normalize.ts` comment, `formspike/work.test.ts`)
được verify browser trong đợt này (case loanCase không scope form
mở Work form hiện "Chưa gắn form", không lỗi) và push cùng tập
main+infra. Phần này thuộc batch song song, không nhận là model types.

### Partial frontend còn lại
- Không lock editor (chưa có pattern lock cho document/template).
- Query datatable mới ở datatable; kpi/chart/list datasource
  queryModel chưa chạy query endpoint (vẫn page-data).
- Work-action payload/response mapping flags observed chưa có UI;
  scope suy từ biến caseInstanceId/processInstanceId/taskId.
- Action editor chưa sửa mappedSubTypes/mappedSubStates/config/i18n
  (giữ round-trip content verbatim khi không sửa các field đó qua UI
  khác — lưu từ editor giữ nguyên field lạ trong content).

## Đợt 2 — dashboardComponent + notification + decisionService (2026-12-18)

Bằng chứng demo observed tối 2026-12-18 (cookie `__2`, dữ liệu test
đã dọn; residue: 1 dashboardComponent test còn trong catalog Work
không xoá được + definitions đã deploy không list/delete được).
Registry 18 → **21 type**. Pattern đợt 1 giữ nguyên: module riêng,
`GET/PUT/DELETE /api/platform-api/<type>-models[/{key}]`, versioned
soft-delete unique `(tenant,key,version)`, content verbatim
unknown-field round-trip, Design gate, tenant khác 404, delete 409
qua `ModelReferenceScanner` (mở rộng nguồn dashboard `widgets_json`
+ SLA definitions), seed 2 lớp (`loanCasesByStatus`,
`loanTaskNotification`, `loanDecisionService`), app package
snapshot/deploy (order: `service → notification → sla → … → action
→ dashboardComponent → form → … → dmn → decisionService → bpmn →
cmmn`). Flyway **V10** một file: 3 bảng definition +
`notification_email_queue.notification_key/version/task_id`.
Credential field trong content bị từ chối trừ `secret://...`
(`ModelContentGuard`, cả 3 type).

### dashboardComponent — done (core)
- Content theo schema observed (`type value|pieChart|barChart|
  lineChart|table`, `category agent|case|process|task|null`,
  `inputParameters`, `queryModel{key}`, `configuration`, `options`,
  `queryResultMapping.aggregationDefinitions`, `previewData`).
  Demo không validator server; local validate cấu trúc (own).
- Runtime catalog `GET /api/platform-api/dashboard-component-definitions`
  (gate Work), `POST .../{key}/query`; không queryModel/source suy
  được → 404 khớp observed. Data qua `queryModel` (thêm
  `DatasourceTypes.QUERY_MODEL` vào `PageDataService.resolveRows`
  gọi `QueryExecutionService`) hoặc source local
  `cases|processes|tasks|slaDefinitions` (**own extension**;
  category fallback case/process/task).
- Dashboard widget `type:"component"` instance
  `{id,componentKey,pinnedVersion?,title?,span,favorite}`: latest
  mặc định, pinned + `updateAvailable`, `componentMissing` khi
  definition mất; endpoint `POST /api/dashboards/{key}/components/
  {widgetId}/query`. Render value→KPI, bar/pie/line (pie/line SVG
  thật tối thiểu), table→datatable. Drawer thêm từ catalog.
- Sửa nợ DashboardService: lookup theo owner, shared xem được nhưng
  không own → 403, invisible → 404 (hết leak existence).
- Editor Design: type/category/source hoặc queryModel/input
  parameters/aggregate/preview thật.

### notification — done (core), partial ghi dưới
- Content entries theo schema observed (14 event, delivery
  email/teams, 15 recipient kind, title/body source
  text/template/default, template keys, botRegistrationKey giữ
  round-trip). Validate rỗng → `missingNotificationEntries` khớp
  observed.
- Email thật qua queue hiện có (`QUEUED` khi SMTP tắt, stamp
  notification key/version/task id). **Teams → 422
  `NOTIFICATION_DELIVERY_UNSUPPORTED`, không fake** (email+teams:
  email vẫn queue, reason ghi teams unsupported).
- Recipients resolve: taskAssignee/owner, candidate users/groups,
  participants/watchers, initiator, involved, instance owner/
  assignee, linkedUser, users/groups explicit (group members qua
  canonical directory, email qua org routing; không bịa email).
  Condition qua `SafeExpressionEvaluator`. Title/body text
  `${path}`; template nối text template model thật (document
  template → 422); **default source là own-decision** (demo chưa
  observed semantics).
- Preview không ghi queue; test-send ghi queue; required parameter
  thiếu → 400 (test-send) / skip có reason (lifecycle).
- Trigger: BPMN/CMMN notification task (prop
  `notificationKey`+`customEventKey`, delegate `notificationTask`)
  raise custom; lifecycle hooks BPMN/CMMN qua engine listener
  (instanceCreated/Completed/Cancelled, taskCreated/Assigned/
  Completed, businessStatusChanged) after-commit, model áp dụng
  qua biến `notificationKey(s)` hoặc `links:[{scopeType,
  definitionKey}]` (**shape links own-decision**, demo chỉ observed
  link 3 tầng). SLA email action: `notificationKey` delegate cho
  model; `bodyType=template`+`bodyTemplateModel` render thật (lấp
  gap cũ backend bỏ qua).
- Editor entries + input parameters + preview/test-send.

### decisionService — done (core), partial ghi dưới
- Content local tương thích khái niệm observed:
  `outputDecisions`/`encapsulatedDecisions` (entry DMN key hoặc
  `{decisionKey,decisionId?,inputMappings,outputMappings}`),
  global mappings, nhận cả stencil shape
  `properties.decisiontablereference={id,key}`, unknown round-trip.
  **Không stencil canvas đầy đủ**; editor 2 section + DMN picker +
  mapping + chạy thử.
- Validate rỗng → `noDecisionService`, chưa link →
  `decisionWithoutDecisionTable` (khớp observed), DMN không tồn
  tại → 422, decisionId phải có trong DMN XML; deploy luôn DMN
  đích.
- `DmnRuntimeService.evaluateDecision(tenant,dmnKey,decisionId,vars)`
  evaluate decision con qua engine thật. Orchestration
  encapsulated→output theo dependency/mapping, cycle → 422, trả
  `outputs+steps`, COLLECT multi-row → `<key>Results`.
  `POST .../decision-service-models/{key}/evaluate` (+alias execute).
- BPMN/CMMN prop `decisionServiceKey` loại trừ `decisionKey`
  (editor + validator + deploy 422 khi cả hai), compile delegate
  `${decisionServiceTask}` qua `ModelTypeTaskCompiler` (cả
  notification task), simulation nhánh tương ứng (notification
  simulation chỉ preview, không queue).

### Verify đợt 2 (số thật, 2026-12-18)
- Backend `ModelTypesBatch2Test` **5/5 PASS**: catalog/data
  source+queryModel/no-query 404/required param/pinned+
  updateAvailable/delete 409/dashboard leak 404 vs shared 403;
  notification validation/preview không queue/test-send QUEUED+
  stamp/teams 422/required 400/template body; notification task +
  lifecycle hooks BPMN/CMMN; decisionService orchestration
  encapsulated→output/cycle 422/tenant 404/task BPMN+CMMN; app
  package order.
- Regression targeted **24/24 PASS**: `ModelTypesBatchTest` 7,
  `ModelingE2eRuntimeTest` 2, `LifecycleAutomationTest` 7,
  `SlaDashboardTest` 2, `DesignHttpTest` 5,
  `SlaEmailNotificationSenderTest` 1.
- Frontend vitest **443/443 PASS** (45 file), build vite PASS,
  `tsc --noEmit` còn 1 lỗi có sẵn (`pageBuilder.ts`), không lỗi
  mới (lỗi `dashed` DashboardsPanel đã sửa khi chạm file).
- Browser Chromium thật (`docs/evidence-model-types-2/`, 6
  screenshot): Home seed 3 model, dashboardComponent editor preview
  `active=1`, notification preview + test-send `QUEUED`,
  decisionService chạy thử `APPROVE`, Work Dashboards tạo
  dashboard + thêm component từ catalog render bar `active 1`,
  mobile 390 overflow 0, **exception 0** (console: favicon 404 +
  package/status 404 chưa deploy package — không phải pageerror).
  Stack đã tắt sau test.

### Partial / nợ đợt 2 (ghi thẳng)
- Teams unsupported 422; notification `default` source + `links`
  shape own-decision; hooks `taskCancelled`, `stageStarted`,
  `stageCompleted`, `milestoneReached`, `identityLinkAdded/Removed`
  chưa nối; CMMN `CASE_ENDED` không phân biệt cancel; identity
  links của task đã completed có thể mất nên
  candidate/participant/watcher rỗng ở taskCompleted.
- Dashboard component source local là own extension; editor chưa
  sửa `subType`/`options`/`previewData`/columns chi tiết (round-trip
  giữ nguyên).
- DecisionService không stencil canvas; decision id engine-global
  theo tenant — hai DMN model trùng decision id collide, bản deploy
  sau thắng.
- Không editor lock (như đợt 1). Flyway V10 chưa validate trên
  Postgres thật (nợ V3–V10). Không redeploy AWS, không dùng cookie
  thêm trong batch này.
- Seed `ensureSeed` race khi 2 request đầu tiên đồng thời (lộ ở
  action seed đợt 1: unique violation 500 một lần, sau seed xong
  không lặp) — chưa sửa, ghi nợ chung pattern.

## Cập nhật 2026-12-19: đã redeploy AWS + validate Postgres

- Flyway V8 + V10 (trong V1–V10) đã apply + validate trên RDS
  PostgreSQL 17.9 thật; action/decision-service/notification models
  smoke 200 qua CloudFront. Chi tiết ở
  `docs/platform-aws-status.md` mục khôi phục 2026-12-19.
