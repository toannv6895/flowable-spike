# Work/Tasks status (2026-12-17)

## Done
- Filter server-side For me / Created by me / Open / Unassigned + counts
  [observed-demo: nhãn filter trong bundle Work + work-instances fields
  assignee/owner/startUserId/dueDate/businessStatus].
- Task detail tabs Comments (mention @user), People (assignee/owner/
  candidate/watcher add-remove), Subtasks (tạo/complete), Documents
  (upload base64/list/download content), Audit trail, History
  [observed-demo: tab labels trong bundle; own: gom audit=history events].
- Actions: Complete (form outcome qua form submit; không form qua actions),
  Save draft (task local variables), More Actions claim/unclaim/delegate/
  reassign/dueDate/priority, Abandon confirm reason (CMMN terminate plan
  item, BPMN delete task + comment) [docs/own semantics].
- CMMN stages: chevron CaseViewPanel đã có từ trước, task thuộc stage,
  stage complete qua plan item transition hiện có.
- Tenant isolation 404, ABAC enforce view/assign/complete.

## Demo khảo sát (cookie 17-12-2026__2)
- GET work-definitions: 3 case simpleApprovalCase/loanCase/
  insuranceOnboardingCase; work-instances fields như trên.
- Bundle labels: filters, Subtasks, Audit trail, People/Documents/History.
- Batch sau (cùng ngày, Olivia cho phép ghi): write-test đầy đủ 2 luồng
  simpleApprovalCase + loanCase, chi tiết
  docs/demo-linkage-write-test-2026-12-17.md. Dữ liệu TEST đã kết thúc,
  chỉ còn historic.

## Bản đồ liên kết observed/docs (đối chiếu local)
- CMMN case -> stage -> human task -> form/outcome -> stage chuyển:
  local có (CaseView, form submit, lifecycle).
- BPMN user task -> form -> complete -> gateway; BPMN gọi CMMN/DMN/service:
  local có compiler/service task/DMN decision, chưa chứng minh mọi tổ hợp.
- SLA gắn case/task -> dueDate/escalation: local có.
- Channel/Event kích hoạt process/case, form actionButton event: local có.
- Service Registry operation gọi từ BPMN/form: local có, gọi thật sandbox BLOCKED.
- Backlog từ write-test: audit trail typed, biến root/parent chuẩn hoá,
  select storage Full cho template, user event listener button đóng case,
  search tasks gồm completed/filterId, document template service task;
  people directory picker, document qua content store tập trung.

## Kiểm chứng
- WorkTasksDepthTest 1/1, vitest 327/327, build OK.
- Browser Chromium 6/6 PASS pageerror 0, mobile 390 không tràn.
- Evidence docs/evidence-work-tasks/ (PNG local, snapshot không mang binary).

## Work shell 3 cột (2026-12-18, đối chiếu ảnh + cookie demo)
- Demo observed: sidebar Create New/Home/APPS/GENERAL (Work/Tasks/
  Reports/Dashboards/Documents); cột danh sách Search + filter
  For me/Created by me/Open + Sort; detail case header
  Assignee/Due/Started, stage stepper, Abandon + More Actions,
  tab Open tasks/Work form/Comments/People/Sub-items/Documents/
  Audit trail/History. API: work-definitions 3 case + appKey/appName,
  work-instances fields assignee/owner/startUserId/dueDate/
  businessStatus, reports 6 loại, dashboards rỗng; documents/
  content/tasks/search endpoint đoán đều 404 (BLOCKED, không có
  endpoint công khai tương ứng qua platform-api).
- Local bổ sung: shell sidebar Create New (case/process/start form)/
  Home/APPS Workspace App/GENERAL 5 mục; cột danh sách search +
  chip filter kèm counts + sort + card instance/task; detail cột
  phải CaseView (stage chevron, plan items, variables) / task detail
  tabs / scope form; Reports 6 thẻ đếm thật từ instance/task,
  Documents kho file đã upload, Dashboards panel riêng, Home tổng quan.
- Partial: detail case chưa có tab Open tasks/Work form/Sub-items
  riêng như demo (task nằm trong plan items, form qua scope), Reports
  chưa date-range/group-by/heat-map thật, Documents chưa kho tập
  trung theo case, Ctrl+K search toàn cục Work chưa có.
- Kiểm chứng: vitest 327/327, build OK, browser Chromium 10/10 PASS
  pageerror 0, mobile 390 không tràn. Evidence docs/evidence-work-shell/.

## Auto-select + detail đầy đủ (2026-12-18)
- Vào Work/Tasks tự chọn mục đầu tiên; đổi filter/search/sort mà mục
  đang chọn không còn trong danh sách thì chọn mục đầu mới; danh sách
  rỗng hiện empty state; user chủ động đóng detail thì không tự chọn
  lại cho tới khi đổi ngữ cảnh danh sách hoặc vào lại section.
- Chọn ngôn ngữ VI/EN chỉ còn một điểm ở topbar cạnh avatar; bỏ
  dropdown góc dưới trái sidebar và các điểm trùng trong Work.
- Detail case: header Assignee/Due/Started By/Started/business
  status, stage stepper, Abandon (terminate case thật) + More Actions
  (user event/discretionary/work form/refresh), tab Open tasks /
  Work form / Comments / People / Sub-items / Documents / Audit
  trail / History với nội dung thật gộp từ task của case.
- Detail task: header assignee/due/started/status, tab Work form đầu
  tiên, Sub-items thay tên Subtasks.
- Evidence docs/evidence-work-autoselect/: browser 14/14 PASS,
  pageerror 0, mobile 390 không tràn.

## P0 UI đợt C: Work creation thật + tab form (2026-12-18 tối, local chưa push)
- Bỏ card `Work / Process mẫu` + mọi creation hardcode "mẫu" ở UI.
  Create New mở modal: case/process definition đã deploy (API mới
  `GET /api/work/definitions`, latest version theo tenant,
  `hasStartForm` cho process) + Workspace App page mở được, search +
  filter All/Case/Process/App. Chọn case/process không start form là
  start instance thật (`POST /api/work/definitions/{kind}/{key}/start`;
  definition authored đi qua modeling runtime giữ security policy/
  sequence/initiator, engine-only start trực tiếp; tenant khác 404).
  Process có start form mở form ngay trong modal, submit tạo instance.
  Seed hiện như definition thường, tên bỏ "(sample)" (Loan approval/
  Loan case; deployment cũ giữ tên cũ tới khi redeploy). Endpoint
  sample cũ còn ở backend cho seed/test, UI không gọi nữa.
- Tab `Work form` đổi thành `Form` chứa form thật trong detail:
  task form / case scope form render bằng form engine, submit/complete
  theo luồng hiện tại (task complete đóng detail, auto-select mục
  tiếp); process scope form ngay trong card detail. Chưa gắn form là
  empty state, lỗi tải InlineError + retry. Variables của case gập
  details dưới form.
- Meta header task/case/process rút gọn (badge + assignee/startedBy +
  due/priority/businessKey khi có + SLA), bỏ key/formKey/UUID thô và
  metadata lặp. Abandon/Cancel gộp một hành động: case chỉ còn
  "Abandon case…" trong More Actions + confirm (action seed Cancel
  Case cùng semantics terminate bị ẩn ở case detail qua excludeKeys);
  task Abandon giữ trong More Actions + reason, xong đóng detail.
  Banner alert Work/CaseView -> toast + InlineError (đợt A), không lộ
  errorCode/HTTP. Loading/empty gọn, primary teal trong Work.
- Kiểm chứng (không browser, đợt cuối): vitest full 440/440 (thêm
  createNewLogic 3), tsc còn 2 lỗi pre-existing ngoài WorkPanel
  (DashboardsPanel, pageBuilder; WorkPanel 7 -> 0), vite build /tmp OK.
  Backend targeted: WorkCreationTest 4/4, FormScopeTest 9/9,
  WorkTasksDepthTest 1/1 (Maven cần truststore dựng từ system CA,
  sandbox thiếu cacerts).
- Partial: definition authored chưa deploy không hiện trong Create
  New (chỉ definition đã deploy); definition suspended vẫn liệt kê,
  start sẽ lỗi thân thiện; case chưa có start form riêng (start trực
  tiếp rồi mở tab Form); Save task vẫn chỉ lưu draft timestamp.
