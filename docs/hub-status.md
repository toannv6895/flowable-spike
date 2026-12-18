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

- Gate Hub là group sẵn có `access-hub` hoặc `admin`, không implement
  ma trận `hub:<area>:<type>:<action>` của Enterprise ở phase 1.
  `access-hub` **không** mở Identity admin write (gate đó giữ
  `admin|access-identity-admin`).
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
- List hợp nhất (case+process+task, job BPMN+CMMN) merge ở service
  với cap 2000 row/nguồn engine, lọc/sort/paginate trên tập đã merge;
  tenant lớn hơn cap thấy row mới nhất — partial, thu hẹp filter là
  cách vòng. Job dedupe theo id, engine sở hữu suy từ scopeType.
- Identity trong Hub chỉ đọc (users/groups của tenant gọi + chính
  tenant đó), không liệt kê tenant khác, không sửa identity.

## Đã làm (done)

### Shell + gate
- Area `hub` cạnh Design/Work (nút topbar icon + nhãn Hub, HubShell
  lazy), sidebar ít chữ: Instances, Jobs, Deployments, Content,
  Indexes, Identity, Audit + badge count (dead-letter đỏ khi > 0).
- Backend enforce 403 mọi `/api/hub/**` khi thiếu `access-hub`/`admin`;
  frontend hiện panel 403 gọn (`canAccessHub` có vitest). Tenant khác
  = 404 mọi lookup; tenant `default` = engine tenant rỗng, tenant
  khác exact (quy tắc chung của spike).

### Instances
- List case/process/task: phân trang, filter type/status/definition/
  thời gian/tìm kiếm (tên, definition, business key, assignee, id),
  gồm cả instance đã xong từ history.
- Detail: biến (đọc, scalar-safe, cap), activity/stage hiện tại,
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
  Rebuild **đồng bộ** như hiện trạng search index.
- Identity read-only users/groups/tenant; Audit list lọc
  category/action (mặc định HUB).

## API contract

Identity header `X-User`/`X-Tenant`/`X-Groups`; cần `access-hub` hoặc
`admin`. Lỗi `{errorCode, message}` (`HUB_FORBIDDEN` 403,
`HUB_NOT_FOUND` 404, `HUB_INVALID` 400, `HUB_CONFLICT` 409).

- `GET /api/hub/overview`
- `GET /api/hub/instances?type=&status=&definitionKey=&q=&from=&to=&page=&perPage=`
- `GET /api/hub/instances/{case|process|task}/{id}`
- `POST /api/hub/instances/{type}/{id}/actions` `{action, reason?}`
  action: `suspend|activate|terminate|delete`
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
- `GET /api/hub/indexes`, `POST /api/hub/indexes/rebuild`
- `GET /api/hub/identity`, `GET /api/hub/audit?category=&action=&limit=&offset=`

## Partial / not-done (phase 2 đề xuất)

- Migration/instance migration (đổi definition version cho instance
  đang chạy), secret/OAuth client quản trị, housekeeping/cleanup job
  [docs] — not-done phase 2.
- Ma trận permission `hub:<area>:<type>:<action>` [docs] — phase 1
  dùng `access-hub`/`admin` phẳng.
- Sửa biến instance, bulk action (retry/delete hàng loạt), incident
  producer riêng, async rebuild index, content reindex riêng (hiện
  rebuild index work + đếm content; content search vẫn DB query).
- List merge cap 2000/nguồn (xem own-decision trên); lock owner không
  có trên public Job API.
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
