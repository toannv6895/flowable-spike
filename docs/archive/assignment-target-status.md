# AssignmentTarget / Picker + Authority — frontend status

Frontend + integration batch1 (2026-12-17, đã verify backend thật).
Contract:
`GET /api/assignment/options?type=&q=` -> `{items:[{type,key,label,source,memberCount,empty}]}`,
`POST /api/assignment/preview {target,context}` -> `{assignee,candidateUsers,candidateGroups,warnings,empty}`.
Endpoint chưa có thì picker fallback local options từ
`/api/identity/users|groups` + `/api/org/users|units|positions`,
preview local chỉ compile (không resolve người thật).

## Đã làm

- `frontend/src/components/assignment/assignmentTarget.ts` — logic thuần:
  normalize/parse/serialize JSON string, compile, derive từ legacy,
  patch BPMN/CMMN, SLA entry conversion, security rules, options/preview
  normalize, validation problem.
- `.../assignment/api.ts` — options/preview client + fallback local.
- `.../assignment/AssignmentTargetPicker.tsx` — picker ít chữ (type
  icon+nhãn ngắn, search + badge nguồn/memberCount/cảnh báo trống,
  expression/amountVariable/amount, fallback một cấp, preview với
  initiator mẫu) + `AuthorityFields` (enforce/amount variable/SoD).
- `.../assignment/SecurityPolicyEditor.tsx` — rules action -> target.
- `.../assignment/slaAssignment.ts` — list/set/add/remove entry trong
  SLA definition JSON.
- Tích hợp: BPMN user task; CMMN Diagram humanTask; Lifecycle
  human/approval (cùng props, chip hiện target); SLA panel
  assignment/escalation (ghi vào JSON editor, entry giữ
  `assignmentTarget` + legacy `selection/value/orgRule`); security
  policy editor ở panel Case CMMN (`caseProps.securityPolicyRules`
  JSON cạnh `securityPolicyKey`); form builder property cho
  userPicker/person/groupOfPeople (`component.assignmentTarget`,
  pickerKind đồng bộ) + runtime `AntdFormView` giới hạn options theo
  target type/key qua assignment options (fallback identity/org).
- Model props `assignmentTarget` JSON string + `authorityEnforce` /
  `authorityAmountVariable` / `segregationOfDuties` (BPMN + CMMN).
  XML `sr:reference` round-trip cả bốn + `securityPolicyRules` cấp case.
  Lifecycle/Diagram/XML cùng một data (test patch Lifecycle -> XML -> import).
- Compile: queue group/role/orgUnit/position ->
  `candidateGroups` = key / `role:<key>` / `org:unit:<key>` /
  `org:position:<key>`; personal user -> assignee; managerOf ->
  `${orgRouting.managerOf(initiator|'key')}`; orgUnitManager ->
  `${orgRouting.orgUnitManagerOf(...)}`; authority ->
  `${orgRouting.authorityFor(amountVariable|amount, initiator)}`;
  caseRole -> `${caseRole_<key>}`; expression -> `${...}`.
  Personal + fallback personal -> ternary null-check một biểu thức.
  Chưa có target: legacy assignee/candidates giữ nguyên; picker derive
  target từ legacy đơn (nhiều candidate/cả assignee+candidate thì
  không suy, BPMN vẫn hiện legacy candidate fields).

## Partial / cần backend

- Đã verify backend thật: options/preview live, picker BPMN/CMMN/
  Lifecycle/SLA + Authority/SoD screenshot `docs/evidence-assignment/`,
  pageerror 0. `orgUnitManager` key = unit code qua bean
  `orgUnitManagerOfUnit`; security rules sync lên registry backend
  (action chưa có chiều riêng).
- Queue + fallback: fallback không compile xuống candidateGroups
  (tránh gộp hai queue); chỉ preview/backend resolve.
- caseRole compile theo quy ước biến `${caseRole_<key>}` — backend
  cần set biến này (hoặc đổi quy ước) thì mới resolve thật.
- Authority enforce/SoD: backend enforce lúc complete (xem
  assignment-authority-status.md).
- Node-level `securityPolicyKey` chưa có editor rules riêng (case-level
  đã có + sync registry).
- Form picker: target dynamic (managerOf/authority/expression) chỉ
  đồng bộ pickerKind, runtime options chỉ scope theo type/key cho
  user/group/role/orgUnit/position/caseRole.
- SLA position target compile static `org:position:<key>` vào
  candidateGroups; matching candidate group này ở runtime là backend.

## Test

- `assignmentTarget.test.ts` 20 tests: compile mọi type, fallback,
  derive legacy, patch, options/preview normalize, SLA entry/list/set/
  add/remove, security rules, XML round-trip BPMN + CMMN (gồm
  Lifecycle patch -> XML -> import, legacy không target giữ nguyên).
- Full vitest 248/248, `tsc --noEmit` sạch, `npm run build` OK.
- Browser thật Chromium: 4 screenshot evidence-assignment, pageerror 0;
  stack đã dừng, port sạch.
