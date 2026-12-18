# Demo write-test liên kết CMMN/BPMN/DMN (2026-12-17)

Olivia cho phép ghi/test trên demo. Dữ liệu test tự tạo tiền tố
`TEST-20261217`, không sửa dữ liệu mẫu. Không ghi giá trị cookie.
Clean-room: chỉ ghi ngữ nghĩa quan sát, không copy asset/text/logo.

## Endpoint xác định được (observed)

- `GET /work/platform-api/work-definitions` — 3 case definition.
- `GET /work/platform-api/case-definitions/{id}/start-form`
- `POST /work/platform-api/case-instances?includeTranslations=true`
  body phẳng: `caseDefinitionId` + biến form ở cấp gốc +
  `flowable_form_outcome`. Gói biến trong `variables:{}` làm biểu thức
  `${root.caseSubject}` lỗi 500. POST cần CSRF: cookie `XSRF-TOKEN`
  server cấp qua GET, gửi header `X-XSRF-TOKEN` + `X-Requested-With`.
- `GET /work/platform-api/tasks/{id}/form|variables|content|comments`
- `POST /work/platform-api/tasks/{id}/complete` body phẳng biến +
  `flowable_form_outcome`; `POST .../comments` 201, comment gắn
  scope case (scopeType cmmn) dù tạo từ task con.
- `GET /work/platform-api/search/tasks|work-instances` — gồm cả task
  đã completed (state), filter theo filterId; `scopeId` bị bỏ qua.
- `GET /work/cmmn-api/cmmn-history/historic-planitem-instances`
  và `GET /work/process-api/history/historic-activity-instances`.
- `GET /work/platform-api/audit-trail?scopeId&scopeType=cmmn` — entry
  hệ thống có type/subType (content/finalized, approval-chain/finalized,
  approval/approved).
- Xoá: `DELETE /work/platform-api/case-instances/{id}` 405;
  `DELETE /work/cmmn-api/cmmn-runtime/case-instances/{id}` 204 với case
  còn active; case đã completed chỉ còn historic.
- BLOCKED: trigger user event listener qua
  `PUT /work/cmmn-api/cmmn-runtime/plan-item-instances/{id}` action occur
  trả 403; `dmn-history/historic-decision-executions` 403;
  channel/event definitions qua platform-api 404 (tenant demo không lộ).

## Luồng 1: simpleApprovalCase (CMMN -> BPMN con theo stage)

Tạo case -> stage "Prepare approving content" chạy process task
(BPMN con `approvalCasePreparingContentProcess`) -> user task form
outcome `finishPreparationDraft` -> stage "Prepare approval chain"
(BPMN con khác) outcome `sendForApproval` -> stage "Approve case":
task "Review and approve" + "Approval overview" song song, overview tự
đóng khi approve xong -> stage "Finalize case" active, case page task
"Case approved", user event listener "Close case" available.
Biến trạng thái `approvalState` chuyển: draft - preparing content ->
setting up approvers -> request in approval -> request approved.
Task con mang `parent`/`root` variables của case; form binding
`{{root.approvalContent}}`, `{{$temp...}}`, `{{$currentUser...}}`.

## Luồng 2: loanCase (CMMN -> BPMN + DMN + SLA + template)

Tạo case (start form 1 field fullName) -> BPMN con `loanApplication`:
user task "Get applicant details" dueDate = create + 4h (SLA
loanApplicationSLA completion/4h) -> service task DMN "Loan advice"
ghi biến `guidance`/`recommendedDecision` -> user task "Review
application" hiển thị guidance, outcome accept/reject/escalate ->
gateway Decision -> "Assign manager" (select storage Full: phải gửi
object {id,name}, gửi chuỗi làm generate document lỗi 500) ->
service task "Create letter" (template) -> "Inform acceptance" ->
end event; case CMMN tự completed khi BPMN con kết thúc.

## Đối chiếu local

Khớp: CMMN stage + process task con, form outcome, DMN ghi biến cho
task sau, SLA dueDate, audit/comment gắn scope, case tự đóng theo con.
Lệch/thiếu cần backlog:
- Audit trail hệ thống typed (type/subType) theo mốc nghiệp vụ.
- Biến `root`/`parent` chuẩn hoá trong task variables payload.
- Select storage Full (lưu object) phục vụ template/document.
- User event listener button trên case page để đóng case thủ công.
- Search tasks gồm completed + filterId semantics.
- Document generate từ template gắn service task (local còn partial).

## Dữ liệu test còn lại trên demo

2 case TEST đã kết thúc: approval case đã xoá runtime (204), loan case
completed tự nhiên. Cả hai còn trong historic/search với endTime.
Không còn task active của dữ liệu test.
