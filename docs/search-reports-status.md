# Search index + Reports heat-map — trạng thái 2026-12-18

Backend + frontend + verify xong local cùng ngày; push main + infra
qua snapshot (thẻ duyệt Olivia, SHA ở báo cáo đợt), không redeploy AWS.
Provenance: 6 report + heat-map [observed-demo 2026-12-18 + docs];
index DB read-model sau `SearchIndexPort`, heat-map theo item startTime,
preset ngày/group-by mặc định, Ctrl+K trong Work [own-decision].

## Quyết định kiến trúc [own-decision, chờ Olivia chốt engine]

- **Không** thêm Quickwit/Elasticsearch/OpenSearch dependency. Index là
  read-model trong app trên DB hiện có (H2 local, PostgreSQL AWS) sau
  interface `SearchIndexPort`; adapter hiện tại `DbSearchIndexAdapter`.
  Gắn engine ngoài sau = viết adapter mới, không sửa search/report/query.
- Enterprise index mutable entity vào ES/OpenSearch, variable extractor
  là model type, query model safe/unsafe + aggregation builder [docs];
  demo Reports 6 loại + heat-map trên index activities, index demo stale
  nhiều giờ [observed-demo 2026-12-18]. Local index đồng bộ after-commit
  nên tươi hơn demo, nhưng text search chỉ là tokenised `LIKE` trên
  `search_text`, **chưa full-text/BM25/ranking/fuzzy**.
- Content item **không** vào index này (đã có Documents query API DOC-10
  trên DB); global search chưa gồm content — partial ghi rõ bên dưới.
- Dashboard aggregation **giữ nguyên** PageDataService (không nối index
  đợt này để không phá favorites/share/widget shape) — partial.

## Đã làm (done, backend)

### Flyway V9 (`V9__search_index_reports.sql`)
- `work_index_item`: tenant, item_type (`case|process|task`), item_id,
  definition_key/name, name, business_key/status, state (engine-ish),
  status (chuẩn hoá `running|suspended|assigned|unassigned|completed|
  terminated|deleted`), assignee/owner/started_by, parent_id, scope_type,
  candidate/participant/watcher/policy-key JSON, variables_json (chỉ biến
  trích xuất), search_text, start/end/due time, completed/deleted flag,
  indexed_at. Unique `(tenant, type, item)`; index DB tenant+type+status,
  definition, assignee, start_time, due_date.
- `work_index_variable`: biến trích xuất typed (text/long/double/boolean).
- `work_index_participant`: relation candidate_user/candidate_group/
  participant/watcher cho lọc quyền.
- `search_variable_extractor`: cấu hình biến trích xuất theo
  (tenant, type, definition_key).
- `search_rebuild_job`: job row rebuild (status/counts/error/times).
- H2 profile: Hibernate `ddl-auto=update` tạo bảng như các module khác;
  Postgres profile: Flyway V9 + validate. **V9 chưa validate trên
  PostgreSQL thật** (nợ vận hành như V3–V8).

### Cập nhật đồng bộ
- Engine event listener BPMN + CMMN (pattern SLA listener): process/case
  started/completed/cancelled/ended, task created/assigned/completed/
  due/name/owner changed, variable created/updated/deleted, business
  status, entity suspended/activated/deleted.
- Refresh chạy **after-commit trong transaction mới (REQUIRES_NEW)**,
  dedupe theo item trong một transaction: biến/identity-link đã final,
  lỗi index không rollback process execution. Độ trễ = đồng bộ trong
  request gốc sau commit, không real-time trong engine transaction.
- Hook Work: claim, task action (complete/abandon/unclaim/delegate/
  reassign/due/priority/save), subtask create, watcher add/remove
  (identity-link không có engine event).
- Complete → status `completed`; terminate/cancel → `terminated`;
  abandon/delete → `deleted` (ẩn khỏi search/report mặc định).
- Rebuild toàn tenant từ runtime + historic (case/process/task),
  idempotent (xoá + ghi lại), job row queryable. Rebuild hiện **đồng bộ**
  (POST trả job đã completed/failed), chưa async.
- Lazy backfill: tenant có dữ liệu engine mà index rỗng (instance tạo
  trước khi có index) tự rebuild một lần ở search/report/query đầu tiên.

### Variable extractor
- Cấu hình theo definition; chưa cấu hình thì trích mọi biến scalar
  (string/number/boolean, cap 100), biến map/list/binary không trích.
- Task: extractor của task definition thắng; không có thì áp extractor
  của definition case/process cha (biến bị loại ở case không rò qua task).

### Query model trên index
- `QueryExecutionService` bỏ scan engine + cap 5000: bool-subset cũ chạy
  trên row lấy từ index, contract API/response giữ nguyên
  (`{data,total,page,perPage,warnings}`).
- Lọc quyền (`case.view`/`process.view`, policy snapshot tại index time)
  **trước** match/count/paging; tenant isolation theo index tenant.
- Partial: bool vẫn evaluate trong app trên row của tenant (chưa đẩy
  xuống engine/DB aggregation), clause subset không đổi.

### Global Work search + Reports API
Xem contract chính xác ở mục dưới. Permission-filtered trước count/
aggregation; không policy = unrestricted trong tenant (như Work list
hiện tại), có policy thì fine permission `<type>.view` quyết định theo
relation snapshot (owner/assignee/candidate/participant/watcher/initiator)
+ effective groups (header ∪ canonical membership ∪ assignment virtual
groups).

## API contract cho frontend

Identity headers như Work: `X-User`, `X-Tenant`, `X-Groups`.
Search/Reports đọc cần `access-forms`; rebuild + extractor ghi cần
`access-modeling-write` hoặc `admin` (dev mode không groups vẫn qua như
các module khác). Lỗi: `{errorCode, message}` + HTTP status
(`SEARCH_INVALID` 400, `SEARCH_NOT_FOUND` 404,
`SEARCH_REPORT_INVALID` 400, `SEARCH_REPORT_NOT_FOUND` 404, gate 403).

### Item view (dùng chung search + report instances/human-tasks)
```json
{"id":"...","type":"case|process|task","definitionKey":"...",
 "definitionName":"...","name":"...","businessKey":"...",
 "businessStatus":"...","state":"...","status":"running|...",
 "assignee":"...","owner":"...","startedBy":"...",
 "candidateUsers":[],"candidateGroups":[],"participants":[],
 "watchers":[],"parentId":"...","scopeType":"cmmn|bpmn",
 "startTime":"ISO|null","endTime":"ISO|null","dueDate":"ISO|null",
 "completed":false,"tenantId":"...","variables":{...}}
```

### Global Work search
- `GET /api/search/work?q=&type=case,process,task&definitionKey=&state=&status=&assignee=&from=&to=&page=0&perPage=50`
- `POST /api/search/work` body cùng field (`q` hoặc `text`, `type` string
  hoặc `types` array).
- `q`: mọi token (tách khoảng trắng) phải khớp substring không phân biệt
  hoa thường trong text đã index (tên, definition, business key/status,
  assignee/owner/starter, candidate/participant, biến trích xuất).
- `from`/`to`: ISO instant, hoặc date-only `yyyy-MM-dd` (from = đầu ngày
  UTC, to = đầu ngày hôm sau UTC, tức gồm trọn ngày `to`); lọc theo
  startTime, khoảng `[from, to)`.
- Response `{items:[itemView], total, page, perPage}`; sort startTime
  giảm dần; perPage cap 200; type lạ → 400 `SEARCH_INVALID`.

### Index admin
- `POST /api/search/index/rebuild` (design write gate) →
  `{id, tenantId, status:"completed|failed", indexed:{case,process,task,total}, error, startedAt, finishedAt}`
- `GET /api/search/index/rebuild/{jobId}` → cùng shape; tenant khác 404.
- `GET /api/search/index/status` →
  `{tenantId, total, byType:{...}, byStatus:{...}, lastRebuild:{...}|null}`
  (đếm toàn tenant, không lọc theo user — chỉ dùng cho admin/status).

### Variable extractor
- `GET /api/search/variable-extractors` (design read) →
  `{items:[{type, definitionKey, variables:[...], updatedAt}]}`
- `PUT /api/search/variable-extractors/{type}/{definitionKey}`
  body `{"variables":["customerName", ...]}` → item như trên.
  Sau khi đổi extractor cần rebuild để áp cho item cũ.
- `DELETE /api/search/variable-extractors/{type}/{definitionKey}` → 204;
  không tồn tại/tenant khác → 404.

### Reports
- `GET /api/reports` → `{items:[{key,name,category:"work",type}]}` 6 key
  demo: `case-instance-count`, `case-instances`,
  `process-instance-count`, `process-instances`, `heat-map`,
  `human-tasks`.
- `GET /api/reports/{key}?from=&to=&groupBy=&bucket=&type=&definitionKey=&state=&status=&assignee=&page=&perPage=`
  hoặc `POST /api/reports/{key}` body cùng field.
- `groupBy`: `definition|state|status|assignee|day|week|type`
  (mặc định: count/instances `definition`, human-tasks `assignee`,
  heat-map `status`); `bucket`: `day|week` (heat-map, mặc định `day`);
  `type`: chỉ heat-map (`case|process|task|all`, mặc định `all`).
- Count: `{key,total,from,to,groupBy,groups:[{key,label,count}]}`
  (key có thể null, label `"(none)"`; groups sort count giảm dần).
- Instances: count shape + `{items:[itemView],page,perPage}`.
- Human-tasks: `{key,total,from,to,groupBy,groups:[{key,label,count,
  open,completed,overdue}],items,page,perPage}`.
- Heat-map: `{key,total,from,to,bucket,groupBy,
  rows:[{key,label}], cols:[{key:"yyyy-MM-dd",label}],
  cells:[{row,col,count,intensity}], matrix:[[count,...],...], max}`.
  Rows = groupBy, cols = bucket thời gian theo startTime (UTC; week bắt
  đầu thứ Hai, label `yyyy-Www`), `matrix[r][c]` khớp rows/cols,
  `intensity = count/max` trong `[0,1]`. Range quá 366 cột → 400
  `SEARCH_REPORT_INVALID` (thu hẹp from/to hoặc bucket=week).
  **Partial:** demo heat-map đọc index activities; local chưa có activity
  index nên cell đếm item case/process/task theo startTime
  [own-decision].

## Frontend (done, 2026-12-18)

- `frontend/src/components/reports/` (`api.ts`, `logic.ts` + test,
  `ReportsPanel.tsx`, `GlobalSearch.tsx`); `WorkPanel.tsx` nối vào,
  CSS trong `styles.css`. Ít chữ, icon/button gọn, không UUID thô,
  không chữ giải thích implementation trong UI.
- Work > Reports thay 6 thẻ đếm cũ: 6 thẻ tổng thật (refetch theo
  filter), chọn report, preset 7d/30d/90d/All/Custom (date from/to),
  group-by definition/status/state/assignee/day/week/type, filter
  definition/state/status/assignee (text debounce 400ms), bảng groups
  + bar, instances/human-tasks list bấm mở detail + pager 20/trang,
  human-tasks cột Open/Done/Overdue (overdue đỏ).
- Heat-map: ma trận màu theo intensity (xanh nhạt→đậm), count trong ô,
  tooltip `row · col: count`, legend 0..max, bucket Day/Week, type
  All/Case/Process/Task, cuộn ngang + tự cuộn tới cột mới nhất,
  row label sticky.
- Global Work search: nút Search (Ctrl K) ở sidebar Work + phím
  Ctrl/Cmd+K khi đang ở Work (Design giữ Ctrl+K riêng), modal gọi
  `/api/search/work` debounce 300ms, lọc All/Case/Process/Task,
  Enter mở kết quả đầu; chọn kết quả mở đúng detail hiện có
  (Task detail / Case view / process scope form), ghim lựa chọn để
  auto-select không ghi đè kể cả item ngoài danh sách hiện tại.
  Reports instances dùng chung đường mở detail này.
- Nút rebuild index chỉ hiện khi groups có `access-modeling-write`
  hoặc `admin`; kết quả/lỗi hiện gọn cạnh nút, xong tự refetch.
- Không đụng Dashboards favorites/share, Documents search, query
  datatable (chỉ thêm section Reports + search modal + pin selection).

## Verify (số thật, 2026-12-18)

- `SearchReportsBackendTest` **5/5 PASS**: lifecycle index khi
  tạo/terminate/complete (case/process/task) + search text/type/assignee;
  6 report đối chiếu số engine (case count/instances, process
  count/instances, human-tasks assignee open/completed, heat-map matrix
  tổng = total, intensity, cols theo range); extractor chặn biến không
  cấu hình (kể cả qua task) + rebuild idempotent + job/status + gate 403;
  permission owner-only policy (outsider search/report total 0, tenant
  khác 0); query model chạy trên index active/completed + backfill khi
  index rỗng; task claim/complete/abandon cập nhật index.
- Regression **25/25 PASS**: ModelTypesBatch 7, WorkTasksDepth 1,
  DashboardApi 1, ContentItemApi 7, ContentRenditionSearch 9.
- Regression thêm **36/36 PASS**: AbacAuditSessionVault 5, FormWorkPage
  10, ModelingHttp 21.
- Môi trường: Maven offline với local repository; surefire dep thiếu
  phải tải một lần qua truststore dựng từ system CA bundle
  (`/tmp/truststore.jks`), không liên quan code.
- Frontend: vitest **390/390 PASS** (38 file, gồm `reports/logic.test.ts`
  6 test mới: preset ngày, group-by mặc định, gate rebuild, màu
  heat-map, title không UUID); `vite build` PASS; `tsc --noEmit` còn
  **9 lỗi có sẵn ngoài batch** (DashboardsPanel `dashed`, WorkPanel
  unused Team/User/Select/Segmented/claimingId/claimTask/InstanceSection,
  pageBuilder thiếu return), 0 lỗi ở `components/reports/`.
- Backend targeted chạy lại: `SearchReportsBackendTest` **5/5 PASS**.
- Browser Chromium thật (`docs/evidence-search-reports/`, script +
  báo cáo + 6 screenshot PNG giữ local): seed 6 case + 5 process +
  complete 2 task + 1 overdue; search API `loan` 22 / biến `SearchSeed`
  10; heat-map matrix tổng = total 22, max 9; UI 6 thẻ 6/6/5/5/22/11,
  heat-map 3 ô màu 2 sắc độ + legend, đổi group-by status→type và
  date-range 30d/7d/All (30/7/1 cột) số đổi đúng, human-tasks
  Open/Done/Overdue, Ctrl+K search `loan` mở đúng Task detail,
  mobile 390 overflow 0, **pageerror 0**. Stack tắt sau test.

## Partial / not-done (ghi thẳng)

- Chưa Quickwit/ES/OpenSearch, chưa full-text/BM25/fuzzy/synonym,
  chưa aggregation builder/unsafe query, bool evaluate trong app.
- Chưa activity/plan-item/user/content-item index; heat-map theo item
  startTime thay activity; global search chưa gồm content/document.
- Dashboard aggregation chưa nối index (giữ PageDataService).
- Rebuild đồng bộ, chưa async/progress từng phần; tenant lớn sẽ chậm
  trong một request. Chưa có lịch rebuild định kỳ/chống stale tự động
  ngoài lazy backfill khi index rỗng.
- Identity-link thay đổi ngoài Work hooks (candidate/participant sửa
  trực tiếp qua engine API) không có engine event → index stale tới
  refresh/rebuild kế tiếp. Relation/policy snapshot tại index time:
  đổi policy definition không tự áp cho item cũ tới khi reindex.
- Abandon task CMMN qua Work đánh dấu deleted ngay; rebuild phân loại
  lại theo historic deleteReason nên có thể hiện lại dạng terminated.
- Sort search cố định startTime giảm dần, chưa relevance/custom sort;
  report chưa export (CSV/BI), chưa lưu report tuỳ biến.
- Flyway V9 chưa validate PostgreSQL thật; chưa redeploy AWS.
- Frontend partial: definition/state/assignee filter là text tự do
  (chưa dropdown gợi ý từ dữ liệu); global search chưa gồm
  content/document, chưa lưu lịch sử/tìm gần đây; heat-map ô không
  bấm drill-down sang instances; reports chưa export/lưu tuỳ biến
  (như backend); rebuild đồng bộ nên nút chờ tới khi xong.

## Cập nhật 2026-12-19: đã redeploy AWS + validate Postgres

- Flyway V9 (trong V1–V10) đã apply + validate trên RDS PostgreSQL
  17.9 thật; reports/search smoke 200 qua CloudFront. Chi tiết ở
  `docs/platform-aws-status.md` mục khôi phục 2026-12-19.
