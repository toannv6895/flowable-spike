# AssignmentTarget + Authority enforcement (backend)

Trạng thái: backend + frontend tích hợp xong (batch1, 2026-12-17).
mvn full 345 run / 0 fail / 6 skipped, vitest 248/248, build OK,
Chromium thật pageerror 0 (evidence-assignment/01..04).

## Contract

```jsonc
// AssignmentTarget
{ "type": "user|group|role|orgUnit|position|managerOf|orgUnitManager|authority|caseRole|expression",
  "key": "…",            // user/group/role/orgUnit/position/caseRole; managerOf: subject user (optional);
                         // orgUnitManager: unit code (optional)
  "expression": "${var}",// expression type, safe subset ${var} | var
  "amount": 300000000, "amountVariable": "loanAmount",   // authority type
  "fallback": { /* AssignmentTarget, khi primary empty */ } }
```

- `POST /api/assignment/resolve` `{target, context:{initiator, assignee, amount, caseRoles:{role:userOrGroup}, variables}, dryRun?}`
  → `{assignee, candidateUsers, candidateGroups, warnings, empty, auditId}`.
  Runtime resolve ghi audit (`assignment_audit`, kind `RESOLVE`); `dryRun:true` không ghi, `auditId:null`.
- `POST /api/assignment/preview` — như resolve, không bao giờ ghi audit.
- `POST /api/assignment/validate` `{targets:[...]}` → `{valid, problems:[{target, message, empty, severity}]}`.
  `severity:"error"` = key không tồn tại/malformed (chặn deploy, `valid:false`);
  `severity:"warning"` = key có thật nhưng hiện 0 member (không chặn).
- `GET /api/assignment/options?type=&q=` → `{items:[{type, key, label, source, memberCount, empty}]}`.
  Không `type`: user/group/role/orgUnit/position. Type context
  (managerOf/orgUnitManager/authority/caseRole/expression) trả 1 item synthetic mô tả.
  Form/design picker dùng endpoint này.
- Permission: identity khai báo cần một trong `admin, access-forms, access-design,
  access-modeling, access-modeling-write` (groups khai báo ∪ canonical membership);
  system identity rỗng bypass (dev mode, như module khác). Tenant qua `X-Tenant`/`X-Tenant-Id`.

## Resolver semantics

- Queue dynamic: `group` → candidateGroups `[<groupKey>]`; `role` → `["role:<key>"]`;
  `orgUnit` → `["org:unit:<code>"]` (gồm sub-unit); `position` → `["org:position:<code>"]`.
  Membership lấy từ canonical group/role read-model + org directory tại thời điểm
  inbox/claim: Work `mine`/claim expand virtual groups của user
  (unit + ancestor units, positions đang giữ, `role:<key>`) nên đổi member không cần sửa task đang chạy.
  Queue hiện rỗng vẫn giữ candidateGroup, `empty:true` + warning (fallback kích hoạt).
- Personal snapshot + delegate: `user`, `managerOf` (subject = key ?? context.assignee ?? initiator),
  `orgUnitManager` (key = unit code, walk-up parent; không key thì unit của assignee/initiator),
  `authority` (holder limit thấp nhất đủ amount, loại initiator, delegate áp dụng),
  `caseRole` binding ra người, `expression` ra người.
  `authority` mà amount vượt mọi limit → `empty:true` (không assign người không đủ thẩm quyền), fallback chạy.
- `caseRole`: `context.caseRoles[key]`; prefix `user:`/`group:` ép kiểu; giá trị trùng org user → người,
  còn lại coi là candidate group (CMMN case role thường bind group). Thiếu binding → empty.
- `expression`: chỉ `${var}` hoặc `var` trần, đọc `context.variables` (initiator/assignee fallback).
  Ngoài subset (method call, toán tử…) → empty + warning, validate báo error.
- `fallback` lồng tối đa 5 cấp.

## Authority enforce khi complete (BPMN + CMMN)

Chỉ enforce khi task opt-in, mặc định tắt (task cũ không bị chặn):

- Biến chuẩn: `srAuthorityEnforce=true`, `srAuthorityAmountVariable=<var>`,
  `srSegregationOfDuties=false` (mặc định SoD bật khi enforce).
- Hoặc `sr:reference authorityEnforce="true" authorityAmountVariable="loanAmount"
  segregationOfDuties="false"` trên userTask/humanTask trong XML đã deploy.
- Amount: biến cấu hình, else `amount`, else `loanAmount`. Đọc từ biến instance hiện có trước
  (submission không hạ được amount / tắt được cờ), submission chỉ lấp khi instance chưa có.
- Initiator: biến `initiator`/`srInitiator`, else start user của instance.
- Check: completer có identity; amount tồn tại; effective limit của completer
  (position của mình + authority được delegate cho mình) ≥ amount;
  SoD completer ≠ initiator, kể cả completer là approval delegate của initiator.
  Không xác định được initiator khi SoD bật → chặn (fail closed, frontend phải set `initiator`).
- Deny = 403 với errorCode rõ: `AUTHORITY_LIMIT_EXCEEDED`, `AUTHORITY_NO_AUTHORITY`,
  `AUTHORITY_SEGREGATION_OF_DUTIES`, `AUTHORITY_AMOUNT_MISSING`,
  `AUTHORITY_INITIATOR_MISSING`, `AUTHORITY_COMPLETER_REQUIRED`.
- Mọi check (allow/deny) snapshot amount/limit/initiator/completer/reason vào
  `assignment_audit` kind `AUTHORITY_CHECK` (transaction riêng, deny rollback vẫn còn audit).
- Đường complete đã gắn: form submit (`FormTaskService`), modeling direct complete
  BPMN+CMMN (`POST /api/modeling/tasks/{id}/complete`, completer = X-User),
  approval link (completer = người tạo link, fail closed).
  Chưa gắn: simulation complete (mô phỏng, không phải complete thật).

## Compile / validate / deploy

- Modeling validate (BPMN/CMMN) quét `assignmentTarget` object / `assignmentTargets` array
  trong content JSON (node props) + `sr:reference assignmentTarget="{...json...}"` trong XML
  (dedupe khi ghi cả hai), validate key/empty theo tenant:
  error → problem `ASSIGNMENT_TARGET_INVALID`, empty-queue → warning `ASSIGNMENT_TARGET_EMPTY`,
  `authorityEnforce` thiếu `authorityAmountVariable` → warning `AUTHORITY_CONFIG_INCOMPLETE`.
- Deploy BPMN/CMMN chặn 422 khi có assignment target error.
- SLA action config: entry `{selection:"assignmentTarget", assignmentTarget:{...}}`
  (hoặc `target:{...}`); `type` bỏ trống thì áp cả assignee/candidateUsers/candidateGroups,
  có `type` thì chỉ áp phần đó. Validator check target theo tenant của SLA definition;
  executor resolve runtime (audit) với context initiator/assignee/amount/variables của SLA scope.
  `orgRule` cũ giữ nguyên tương thích.
- Security policy: `POST /api/design/security-policies`
  `{key, allowedGroups?, assignmentTargets?}` (ít nhất một trong hai; target validate khi save).
  Runtime check subject: user khớp target (queue membership / personal resolve ra user /
  authority = có limit đủ amount context, không amount thì có limit bất kỳ) hoặc groups khớp
  `allowedGroups`. Đã thread caller user vào process/case start + CMMN trigger/plan.
  Policy có target thì user khai báo bị check thật kể cả khi không khai groups
  (dev bypass chỉ còn cho policy không target hoặc caller không user không groups).

## Partial / chưa làm

- Chưa có API đọc audit (chỉ ghi + repository nội bộ).
- `candidateUsers` hiện luôn rỗng từ resolver (queue đi candidateGroups, personal đi assignee);
  field giữ trong contract cho SLA/policy dùng.
- Authority target trong security policy không có amount context ở start/trigger/plan
  nên chỉ check "có limit"; muốn check theo amount cần truyền amount vào enforce (chưa có caller nào có).
- Case role context cho SLA executor chưa bind (caseRoles rỗng) — target caseRole trong SLA sẽ empty + fallback.
- Simulation complete không authority-enforce.

## Integration fixes batch1 (2026-12-17)

- `orgUnitManager` key = unit code: bean mới
  `orgRouting.orgUnitManagerOfUnit('code')` (walk-up + delegate);
  `orgUnitManagerOf(userId)` giữ cho subject user/initiator. FE compile/
  derive + picker options (units) + SLA entry (`unitCode`, legacy
  `userId` không suy thành key) đã khớp.
- SLA user slices (`candidateUsers`/`participantUsers`/`watcherUsers`)
  nhận personal target qua assignee (resolver để candidateUsers rỗng).
- Security policy: FE sync rules trong model lên registry
  `POST /api/design/security-policies` (targets gộp dedupe; chiều
  action chưa có ở backend, giữ trong model) để runtime enforce.
- Live check: options orgUnit branch/credit; preview
  orgUnitManager/branch -> director1. Screenshot BPMN/CMMN Diagram/
  Lifecycle/SLA picker + Authority/SoD: `docs/evidence-assignment/`.
