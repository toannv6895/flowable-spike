# Hub phase 1 — trạng thái 2026-12-18

Backend + frontend + verify xong local cùng ngày; push main + infra
qua snapshot (thẻ duyệt Olivia, SHA ở báo cáo đợt), không redeploy
AWS, không dùng cookie demo. Không migration mới (không Flyway V10).

Provenance: cấu trúc Hub (sidebar nhóm, instances detail
variables/tasks/jobs/content, suspend/activate/terminate/delete +
reason, jobs execute/move/reschedule/delete + stacktrace, deployments
delete, content items list/preview/versions/renditions/download/
reindex, indexes reindex, permission `hub:<area>:<type>:<action>`)
theo Flowable Enterprise Hub documentation 2026.1 [docs]; demo Hub
404 nên **không** mục nào là observed-demo. Nguồn:

- https://documentation.flowable.com/latest/user/hub/introduction
- https://documentation.flowable.com/latest/user/hub/work-instances
- https://documentation.flowable.com/latest/user/hub/tasks
- https://documentation.flowable.com/latest/user/hub/maintenance/jobs
- https://documentation.flowable.com/latest/user/hub/maintenance/deployments
- https://documentation.flowable.com/latest/user/hub/content/content-items
- https://documentation.flowable.com/latest/user/hub/maintenance/indexes
- https://documentation.flowable.com/latest/user/hub/hub-configuration/access-control

## Quyết định [own-decision]

- Gate Hub theo ma trận permission mịn `hub:<area>:<type>:<action>`
  [docs] (wave1 adv-11): permission string nằm trong groups của
  caller (IdP claim/identity admin), `*` wildcard một cấp (cuối
  chuỗi phủ phần còn lại), cấp action nào cũng kéo theo `read` của
  area/type đó. Role dựng sẵn map lên group cũ [own-decision]:
  `access-hub`/`admin` = Operator (mọi action),
  `access-hub-readonly` = Reader (chỉ read). Housekeeping execute
  đúng tên docs `hub:instance:housekeeping:execute`, audit read
  `hub:permission:audit:read`. `access-hub` **không** mở Identity
  admin write (gate đó giữ `admin|access-identity-admin`); một
  permission mịn đơn lẻ không mở Inspect (gate phẳng cũ).
- Không có system bypass cho identity rỗng trên `/api/hub/**` (khác
  Work/Form): Hub là bề mặt vận hành phá huỷ được, identity rỗng = 403.
- Audit category mới `HUB`, bật sẵn local (Enterprise mặc định tắt
  audit Hub [docs]); mọi thao tác ghi ghi SUCCESS **và** FAILURE
  (kể cả guard chặn, vd deployment delete khi còn instance chạy),
  reason nằm trong audit detail. Xem detail/download content cũng
  ghi audit.
- Xoá content item trong Hub là vượt docs (docs không có xoá content
  trong Hub), theo yêu cầu đợt này, có audit + confirm + reason.
- Seed `olivia` được bổ sung `access-hub` (IdentityDefaults +
  application.properties + frontend default groups) để demo/test chạy.
- List hợp nhất (case+process+task, job BPMN+CMMN, deployment):
  filter tenant/definitionKey/thời gian/status đẩy xuống engine,
  mỗi nguồn lấy tối đa cửa sổ `(page+1)*perPage` (≤10.000, vượt =
  400 "page too deep") rồi merge-sort; `total` là `count()` engine
  khi predicate exact. `q`/status suy diễn (assigned/unassigned/
  completed/terminated, task suspended) và `engine=bpmn` của job
  không đẩy exact được: post-filter + cờ `totalIsLowerBound` khi
  nguồn vượt cửa sổ, không tuyên bố exact. Task/job đọc một nguồn
  bảng chung (không cộng BPMN+CMMN tránh đếm đôi); engine sở hữu
  của job suy từ scopeType. `truncated`/`scanLimit:null` giữ 1 đợt
  deprecated. Detail sub-list còn cap 2000 kèm cờ
  `activitiesTruncated`/`historyTruncated`/`tasksTruncated`.
- Identity trong Hub chỉ đọc (users/groups của tenant gọi + chính
  tenant đó), không liệt kê tenant khác, không sửa identity.

## Đã làm (done)

### Shell + gate
- Area `hub` cạnh Design/Work (nút topbar icon + nhãn Hub, HubShell
  lazy), sidebar ít chữ: Instances, Jobs, Deployments, Content,
  Indexes, Identity, Audit + badge count (dead-letter đỏ khi > 0).
- Backend enforce 403 mọi `/api/hub/**` theo permission mịn của
  từng endpoint (operator/reader qua theo vai, custom role chỉ qua
  area được cấp);
  frontend hiện panel 403 gọn (`canAccessHub` có vitest). Tenant khác
  = 404 mọi lookup; tenant `default` = engine tenant rỗng, tenant
  khác exact (quy tắc chung của spike).

### Instances
- List case/process/task: phân trang, filter type/status/definition/
  thời gian/tìm kiếm (tên, definition, business key, assignee, id),
  gồm cả instance đã xong từ history.
- Detail: biến scalar/object/list render JSON đệ quy (mask khoá
  nhạy cảm mọi cấp lồng, cap depth 5/node 500/text 2000), ghi
  object/list với cap depth/node/64KiB, version token `v2:`
  canonical JSON (token v1 cũ = 409 reload), activity/stage hiện tại,
  lịch sử activity/plan-item, task liên quan, documents liên quan
  (scope/task/process, latest version).
- Suspend/activate process; terminate/delete case/process/task có
  confirm + reason + audit. Case delete xoá cả historic. **Case CMMN
  không suspend được** (giới hạn engine): UI không có nút, API trả
  400 rõ ràng. Sửa biến: chưa làm (phase 2).

### Jobs / incidents
- List executable/timer/suspended/dead-letter/history cả BPMN+CMMN
  không đếm trùng, filter engine/tìm kiếm/chỉ-có-exception, counts
  theo kind. Detail exception/stacktrace/retries/due/lock (lock không
  có trên public Job API của Flowable 8 nên thường `—`).
- Retry dead-letter (move về executable, tuỳ chọn execute ngay —
  mặc định bật trong UI vì async executor tắt mặc định
  `sla.timer.mode=poller`, move không tự chạy), execute, reschedule
  timer (trả job id mới), set retries (API), delete. Mọi action audit.
- Incident: chưa có producer incident riêng trong codebase nên
  "incidents" = dead-letter count + lọc exception; không fake row —
  partial ghi rõ.

### Deployments / definitions
- List deployment BPMN+CMMN theo tenant + definition key/version,
  detail resources + running instance count, xem XML/model resource,
  suspend/activate process definition version.
- Xoá deployment: còn instance chạy + không cascade = 409; cascade
  phải tick rõ trong confirm; audit cả hai trường hợp.

### Content Items (DOC-11)
- Duyệt toàn tenant (latest version, file), filter scope/type/tên/
  creator, detail preview (thumbnail rendition)/versions/renditions,
  download, xoá có audit. Service riêng tenant-scoped
  (`ContentService.deleteForHub/downloadForHub`,
  `RenditionService.*ForHub`), không nới permission Work; special
  folder vẫn bị chặn xoá.

### Indexes / Identity / Audit
- Trạng thái index + counts theo type/status + content count, rebuild
  từ UI nối job hiện có, gate Hub (gate Design-write cũ giữ nguyên).
  Rebuild **đồng bộ**, upsert-trước/xoá-stale-sau dưới claim DB
  1 job/tenant (chồng → 409, heartbeat reclaim job chết); status kèm
  `activeJob/extractorStale/dirtyPending`. Purge admin
  (`POST /api/hub/indexes/purge`, cùng gate write như rebuild) xoá
  hàng variable/participant mồ côi + replay dirty, không xoá item
  row. Thu hẹp/xoá extractor scrub biến khỏi index ngay trong cùng
  transaction.
- Identity read-only users/groups/tenant; Audit list lọc
  category/action (mặc định HUB).

## API contract

Identity header `X-User`/`X-Tenant`/`X-Groups`; cần `access-hub` hoặc
`admin`. `X-Tenant-Id` là alias của `X-Tenant` ở mọi module: gửi một
trong hai đều được, gửi cả hai mà khác nhau thì 400
`TENANT_HEADER_CONFLICT` (không chạy lặng lẽ ở tenant mặc định).
Lỗi `{errorCode, message}` (`HUB_FORBIDDEN` 403,
`HUB_NOT_FOUND` 404, `HUB_INVALID` 400, `HUB_CONFLICT` 409,
`HUB_VARIABLE_CONFLICT` 409, `HUB_INSTANCE_SUSPENDED` 400,
`HUB_VARIABLE_TRUNCATED` 400, `HUB_UNAVAILABLE` 503 khi chỉ mục
kiểm toán tắt). Ghi biến: detail trả `variableVersions` (token mỗi
biến), write gửi lại `expectedVersion` (alias `version`; `"absent"`
khi tạo mới) — token cũ hoặc ghi đè biến đã có mà không gửi token
đều 409 `HUB_VARIABLE_CONFLICT`, tải lại rồi thử lại. Tạo biến mới
không cần token. `limit<=0`/`offset<0`/khoảng ngày ngược ở audit +
instances là 400, không kẹp lặng lẽ.

- `GET /api/hub/overview`
- `GET /api/hub/instances?type=&status=&definitionKey=&q=&from=&to=&page=&perPage=`
- `GET /api/hub/instances/{case|process|task}/{id}`
- `POST /api/hub/instances/{type}/{id}/actions` `{action, reason?}`
  action: `suspend|activate|terminate|delete`
- Instance migration (HUB-03 thu hẹp, quyền
  `hub:instance:work:migrate`, reader 403 kể cả validate):
  `POST /api/hub/instances/{case|process}/{id}/migration/validate`
  `{toDefinitionId, activityMappings?|planItemMappings?, variables?}`
  → `{valid, errors[], from, to}` (dry-run, không đổi trạng thái);
  `POST .../migration` cùng body + `reason?` → validate lại phía
  server, invalid 422 `HUB_MIGRATION_INVALID` + `errors[]`, đã
  kết thúc/suspended 409, khác tenant/không tồn tại 404, khác key
  400; `POST /api/hub/instances/migration/bulk`
  `{items:[{type,id}] ≤100, toDefinitionId, ...}` → per-item
  `{ok, alreadyMigrated?, errorCode?}` (retry item đã ở đích là
  no-op). BPMN qua `ProcessMigrationService`, CMMN qua
  `CmmnMigrationService` (OSS) [docs]; audit
  `instance.migrate` SUCCESS/FAILURE từng instance, không ghi giá
  trị biến. Ngoài phạm vi: historic/cross-key migration, pre/post
  script/expression, async batch.
- `GET /api/hub/jobs?kind=&engine=&q=&onlyException=&page=&perPage=`
  (kèm `counts`), kind: `deadletter|executable|timer|suspended|history`
- `GET /api/hub/jobs/{bpmn|cmmn}/{kind}/{id}` (kèm `stacktrace`)
- `POST /api/hub/jobs/{engine}/{kind}/{id}/actions`
  `{action, retries?, executeNow?, dueDate?, reason?}` action:
  `execute|retry|move|reschedule|retries|delete`; reschedule trả id mới
- `GET /api/hub/deployments?engine=&q=&page=&perPage=`
- `GET /api/hub/deployments/{engine}/{id}` (+ `resources`,
  `runningInstances`), `GET .../resource?name=`
- `POST /api/hub/deployments/{engine}/{id}/delete` `{cascade, reason?}`
- `POST /api/hub/definitions/{id}/actions` `{action: suspend|activate}`
- `GET /api/hub/content-items?q=&scopeType=&mimeType=&definitionId=&createdBy=&page=&perPage=`
- `GET /api/hub/content-items/{id}`, `GET .../download`,
  `GET .../preview?kind=thumbnail|pdf`, `POST .../delete` `{reason?}`
- `GET /api/hub/indexes`, `POST /api/hub/indexes/rebuild`,
  `POST /api/hub/indexes/purge` (cùng gate `hub:index:rebuild`
  write; reader 403, claim đang giữ 409 `HUB_CONFLICT`)
- `GET /api/hub/secrets`, `PUT|DELETE /api/hub/secrets/{name}`
  (tenant secret write-only, gate `hub:secret:read|write`, reader
  chặn cả read; chỉ metadata, không bao giờ trả giá trị; thiếu
  khoá mã hoá → 503 `HUB_SECRET_UNAVAILABLE`; bảng `tenant_secret`
  do Flyway V31 tạo ở profile postgres, profile dev/mặc định
  (Flyway tắt) do schema-init cùng DDL V31 tạo)
- `GET /api/hub/identity`, `GET /api/hub/audit?category=&action=&from=&to=&limit=&offset=`
  (from/to ISO instant, lọc thật; ngày ngược/sai định dạng → 400 như
  mọi endpoint audit khác — wave1b adv-6)

## Partial / not-done (phase 2 đề xuất)

- OAuth client quản trị, housekeeping/cleanup job
  [docs] — not-done phase 2. (Tenant secret store write-only đã
  làm, xem endpoint trên; nối `resolveForTenant` vào caller
  Service Registry/Event + UI secret là carry-over. Instance
  migration thu hẹp đã làm,
  xem endpoint trên; historic migration + mapping subprocess/call
  activity phức tạp vẫn not-done.)
- Ma trận permission mịn đã enforce (trên); chưa có UI quản trị
  role/permission riêng trong Hub Configuration (gán qua identity
  groups) và chưa tách cluster/hub role type như docs — partial.
- Housekeeping wizard thủ công [docs]: phạm vi Process/Case, lọc
  definition + retention, preview counts + sample trước khi xoá
  (preview rỗng không cho chạy), tên run + batch size, run thật
  async có Stop (STOPPED, giữ counts một phần), monitor lọc
  status/scope. Chưa có filter business key/start-finish range
  riêng và compute/delete parts như docs — partial.
- Sửa biến instance, bulk action (retry/delete hàng loạt), incident
  producer riêng, async rebuild index, content reindex riêng (hiện
  rebuild index work + đếm content; content search vẫn DB query).
- `q` deployment thu hẹp name/key/id; lọc theo definition dùng
  `definitionKey` exact mới. Lock owner không có trên public Job
  API. Inspect biến object/list chưa đồng bộ (carry-over).
- Executor tắt mặc định: retry không execute-ngay sẽ nằm executable
  chờ executor/poller; UI mặc định tick Execute now.

## Verify

- Backend `HubBackendTest` 3/3: gate 403 (kể cả identity rỗng),
  tenant 404, instance lifecycle + case suspend 400, dead-letter
  retry+execute thật, timer reschedule+execute thật, deployment
  guard 409 + XML + delete, content admin/download/preview/delete,
  index rebuild, identity, audit HUB SUCCESS/FAILURE.
- Regression: SearchReports + WorkTasksDepth + ContentItemApi +
  ContentRenditionSearch 22/22.
- Frontend vitest 395/395 (hub logic 5), `npm run build` PASS,
  `tsc --noEmit` đúng 9 lỗi nền cũ, không lỗi mới.
- Browser Chromium thật: `docs/evidence-hub-phase1/` (script +
  báo cáo + screenshot đánh số, PNG giữ local), pageerror 0, mobile
  390 overflow 0, suspend/activate + rebuild thật qua UI, seed đã dọn,
  stack đã tắt, port sạch.

- Wave1 dev (đợt finding r2, 2026-12-20): sửa 15/15 finding qua vote
  (audit detail tiếng người, empty state đúng ngữ cảnh, chỉ mục gắn
  nhãn mốc, instances 1 mục có khung + chi tiết có tên, chip
  aggregation toggle + xem thêm, nhật ký tắt có bước tiếp theo,
  chi tiết kỹ thuật có nhãn, nút dựng lại có chữ, biến dài không
  ghi ngược bản cắt, masking mở rộng session/cookie/privateKey/
  pwd/authHeader, xoá biến không tồn tại 404, housekeeping config
  rỗng 400, content audit có scope + tên tài liệu, filter sai giá
  trị 400 nhất quán). Evidence: reports wave1
  `hub-audit-dev-r2-*.png`, `hub-audit-dev-r2-api-probe.txt`;
  Maven suite BLOCKED (parent POM không có trong local repo),
  compile javac + probe API/Chromium thật PASS. Chưa push.
