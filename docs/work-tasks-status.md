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
- Không ghi dữ liệu lên demo trong batch này: endpoint tạo work instance
  không xác định chắc từ bundle, tránh ghi sai vào dữ liệu mẫu.
  => Chưa có dữ liệu test cần dọn trên demo.

## Bản đồ liên kết observed/docs (đối chiếu local)
- CMMN case -> stage -> human task -> form/outcome -> stage chuyển:
  local có (CaseView, form submit, lifecycle).
- BPMN user task -> form -> complete -> gateway; BPMN gọi CMMN/DMN/service:
  local có compiler/service task/DMN decision, chưa chứng minh mọi tổ hợp.
- SLA gắn case/task -> dueDate/escalation: local có.
- Channel/Event kích hoạt process/case, form actionButton event: local có.
- Service Registry operation gọi từ BPMN/form: local có, gọi thật sandbox BLOCKED.
- Backlog: demo write-test đầy đủ liên kết khi xác định endpoint an toàn;
  audit trail sâu kiểu Enterprise (historic task log), people directory
  picker, document qua content store tập trung.

## Kiểm chứng
- WorkTasksDepthTest 1/1, vitest 327/327, build OK.
- Browser Chromium 6/6 PASS pageerror 0, mobile 390 không tràn.
- Evidence docs/evidence-work-tasks/ (PNG local, snapshot không mang binary).
