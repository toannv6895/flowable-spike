# RBAC nền — lát 1 (2026-12-24, branch hub-rbac-core-20261224)

Nhãn: thiết kế own-decision theo research RBAC + audit
2026-12-24; permission hub trong catalog là observed (nguyên văn
chuỗi đang enforce), phần catalog còn lại own-decision. Chưa
phải parity claim.

## Đã xây (module `security`, chủ sở hữu access policy)

- **Permission registry** `module:resource:action`: catalog nền
  trong `PermissionRegistry` (hub nguyên văn + identity/design/
  work/inspect/governance/audit/data/dashboard) cộng điểm đăng
  ký `security.api.PermissionContribution` để module tự khai báo
  dần. Admin không tự chế chuỗi: grant chỉ hợp lệ khi khớp ít
  nhất một permission đã đăng ký; `*` được ở segment
  resource/action, không ở module.
- **Role tenant-scope version hoá**: draft → publish đóng băng
  `content_hash` SHA-256 trên dạng chuẩn → retire; một draft +
  một published cho mỗi (tenant, roleKey); bản published cũ tự
  retired khi publish bản mới; chỉ published có hiệu lực.
- **Gán user/group**, có thể thu hẹp theo scope
  (`tenant` rộng nhất, rồi workspace/app/resourceType... kèm
  key). Retire không xoá assignment.
- **Quyết định** một engine thuần (`RbacDecisionEngine`): scope
  hẹp thắng scope rộng, cùng độ hẹp deny thắng allow, không
  khớp deny mặc định; permission chưa đăng ký/danh tính rỗng
  deny fail-closed. Độ hẹp đo trên đường scope của yêu cầu
  (rộng → hẹp), cả scope grant và scope gán đều phải khớp.
- **Guard admin cuối**: publish/retire/bỏ gán không được làm
  tenant mất chủ thể cuối cùng giữ `identity:role:admin` ở scope
  tenant (tenant chưa có admin RBAC vẫn bootstrap bằng group
  `admin` cũ, không bị chặn).
- **Shadow differential mặc định** (`spike.rbac.shadow-enabled`,
  mặc định true): `RbacAccess.shadowCompare` chạy quyết định
  RBAC song song enforce hiện tại, ghi `rbac_shadow_decision`
  (kể cả khớp), hiệu lực luôn là quyết định cũ; lỗi shadow
  không phá đường chính. Enforce hiện tại không bị đụng.
- **API quản trị + mô phỏng** `/api/rbac/**`, chỉ admin tenant
  (group `admin` hoặc `identity:role:admin`), tenant từ danh
  tính, chéo tenant 404, danh tính rỗng 403:
  `GET permissions`, `GET/PUT/DELETE roles/{key}[/draft|/publish|/retire|/versions]`,
  `GET/POST/DELETE roles/{key}/assignments[/{id}]`,
  `POST simulate`, `POST effective-permissions`,
  `GET shadow/decisions`, `POST shadow/compare`.
  Mô phỏng dùng chính engine quyết định.
- **Migration V58** (`rbac_role`, `rbac_role_assignment`,
  `rbac_shadow_decision`); dev H2 dùng schema initializer khi
  Flyway tắt, theo mẫu secrets.

## Chưa làm / partial (ghi rõ)

- Chưa bật enforce RBAC ở bất kỳ cổng hiện tại nào; chưa nối
  `shadowCompare` vào cổng thật (hub/design/work...) — lát sau
  nối từng module sau chu kỳ shadow sạch, đóng carry-over F-01.
- Chưa seed role hệ thống từ hiện trạng (admin/modeler/reader/
  approver/hub-admin, mapping `group:admin`/`allowedGroups`).
- Module chưa tự đăng ký permission qua `PermissionContribution`
  (catalog nền giữ tạm); chưa UI quản trị/mô phỏng (lát 2).
- Guard admin cuối xét chủ thể được gán trực tiếp/group, không
  suy diễn qua deny lồng nhau ngoài engine quyết định.
- V58 chưa chạy trên PostgreSQL thật (H2 + DDL initializer đã
  test); cần vòng PG trước merge nếu muốn bằng chứng PG.

## Kiểm chứng

Xem báo cáo branch: test module security (engine/service/
controller, H2 thật), arch-gate, quét credential trước push.

## Lát 2 — enforce (2026-12-24, branch hub-rbac2-a-20261224)

Nhãn: own-decision theo research RBAC + contract
`hub-rbac-environment-contract.md` + finding QA đội D
(D-01..D-06, D-08). Permission Hub 4 segment là nguyên văn
chuỗi đang enforce [docs/observed trong code].

- **Seed hệ thống idempotent** theo tenant (lười ở lần chạm
  cổng đầu + `POST /api/rbac/system-roles/seed`): admin /
  modeler / reader / approver / hub-admin, cộng role phụ theo
  bề mặt reader-hub / reader-design / reader-work / inspector
  cho mapping group cũ (`admin`, `access-hub`,
  `access-hub-readonly`, `access-design`, `access-modeling`,
  `access-modeling-write`, `access-forms`, `access-inspect`,
  `approvers`, `access-identity-admin`). Role phụ gán ở scope
  tenant để deny tenant thắng allow khi xung đột. Seed không
  ghi đè định nghĩa admin đã tuỳ biến/retire, chỉ bổ sung
  mapping còn thiếu. `allowedGroups` map qua
  `POST /api/rbac/system-roles/allowed-groups`: reader thu hẹp
  `resourceType:<key>`, idempotent.
- **Shadow nối cổng thật + enforce authority**: interceptor
  chạy trước controller cho `/api/hub|design|modeling|work|
  forms|pages|inspect|audit` và owning-module quản trị
  (`service-registry`, `data-objects`, `data-dictionary`,
  `master-data` — đóng F-01 direct API ở các đường này).
  Permission theo endpoint thật (vd `hub:job:read`,
  `hub:index:rebuild`, `design:model:publish` cho direct
  deploy, `inspect:instance:delete`). Mọi yêu cầu ghi shadow
  differential; enforce bật theo thứ tự cấu hình
  `spike.rbac.enforce.hub|design|work|inspect` (mặc định bật,
  fail-closed): grant allow mở bề mặt kể cả group legacy thiếu
  (bổ sung group legacy tương đương cho cổng module sở hữu),
  grant deny đóng bề mặt kể cả group legacy đủ. Tắt một bề mặt
  quay về shadow thuần của bề mặt đó. Thiếu user là 403 kể cả
  khi có group (Work giữ 401). Governance app-role và
  `/api/rbac/**` giữ cổng riêng.
- **Catalog 3+4 segment**: registry/engine nhận permission
  Hub 4 segment đang enforce (`hub:instance:work:*`,
  `hub:instance:housekeeping:*`, `hub:permission:audit:read`,
  tenant-variable/incident/batch/system, `hub:role:*`,
  `hub:environment:*`, `hub:access:read|write`).
- **Cổng quản trị vai trò theo contract**: `hub:role:read`
  xem, `hub:role:write` sửa, `access-hub`/`admin` toàn quyền,
  admin qua assignment RBAC vào được; thiếu user/tenant 403
  (không rơi vào tenant `default`), group trùng dedupe.
- **Guard admin cuối hiệu lực + race**: xét deny qua group
  (trường hợp xấu nhất membership), khoá theo tenant giữ qua
  commit quanh publish/retire/unassign. Scope malformed
  (type rỗng kèm key, tenant kèm key) bị 400 thay vì nới
  thành tenant. `listRoles` hiện bản published; ghi draft với
  `expectedVersion` lệch bị 409.
- **PostgreSQL**: V58 áp thật trên PG17 + seed/cổng/shadow
  chạy thật; sửa `insertAssignment` lấy generated key cột
  `id` (PG trả mọi cột với RETURN_GENERATED_KEYS, H2 không
  bắt được).

### Carry-over lát 2 (ghi rõ)

- Gán role cho user không tồn tại chưa kiểm directory
  (ADM-13): directory tenant trống không phân biệt được user
  IdP hợp lệ chưa đồng bộ với ghost; cần quyết định nguồn
  directory chuẩn trước khi chặn.
- Audit thao tác quản trị RBAC (D-07) chưa nối audit thống
  nhất; shadow log thủ công vẫn ghi được qua API admin.
- Frontend adapter vai trò (SCREEN_PERMISSIONS, deny/scope
  khi sửa role, simulate UI) thuộc đội UI; backend đã cấp đủ
  permission/deny/scope.
- Endpoint ngoài các prefix trên (vd identity admin, SLA,
  channel) chưa qua cổng RBAC; governance giữ app-role riêng.
- `HubParity20261224Test` 3/3 fail sẵn trên main `8e2c3c93`
  (404 tenant-variables/panels/incidents), không phải
  regression lát này — đã đối chiếu cây main sạch.
## Lát 2 cứng hoá (2026-12-24, branch hub-rbac2-b-20261224)

Own-decision, migration dự kiến **V59** (integrator đánh lại số):
`rbac_sod_rule`, `rbac_publish_approval`, cột
`expires_at`/`reason` trên `rbac_role_assignment`.

- **Permission nhạy cảm**: registry đánh dấu `sensitive` theo hành
  động (`admin/delete/export/approve/publish/rebuild/backfill`)
  + danh sách tường minh (`hub:secret:write`, `hub:oauth:write`,
  `inspect:*:update`, `identity:user/group:update`); mẫu wildcard
  bao phủ permission nhạy cảm tính là nhạy cảm.
- **SoD tĩnh**: cặp role xung đột cấu hình theo tenant
  (`GET/PUT/DELETE /api/rbac/sod-rules[/{ruleKey}]`, lý do bắt
  buộc). Kiểm lúc gán (trực tiếp + qua group theo membership
  chuẩn của identity), lúc publish và lúc bật quy tắc (đã có chủ
  thể giữ cả hai role thì 409 `RBAC_SOD_CONFLICT`, thu hồi gán
  trước). Chéo tenant không lộ quy tắc/role.
- **SoD động**: không tự gán role nhạy cảm cho mình (trực tiếp
  hoặc qua group mình thuộc) 403 `RBAC_SOD_DYNAMIC`; cổng
  `RbacAccess.decideSensitive(..., counterpartUserId)` deny
  `sod-dynamic-self-approval` khi người thực hiện trùng người
  tạo/yêu cầu ở permission nhạy cảm — cổng enforce từng module
  (đội A) gọi cổng này, lát này không đụng enforce hiện tại.
- **Step-up**: publish/duyệt publish/gán/retire role nhạy cảm và
  sửa quy tắc SoD qua `StepUpGuard` của identity với action
  `rbac-admin` (alias sang `identity-config` cho policy cũ; policy
  tenant quyết định MFA, guard vắng mặt chỉ ở unit test).
- **Duyệt hai người**: publish draft chạm permission nhạy cảm
  trả **202** + yêu cầu duyệt (`GET /api/rbac/publish-approvals`,
  `POST .../{id}/approve|reject`); người duyệt phải khác người
  yêu cầu và người sửa draft, khoá theo draft version + hash,
  hạn duyệt 72 giờ, sửa draft làm yêu cầu pending hết hiệu lực.
  Tenant một admin duy nhất không publish được role nhạy cảm cho
  tới khi có admin thứ hai (không break-glass, chủ đích).
- **Gán trực tiếp user**: bắt buộc `reason` + `expiresAt` tương
  lai, tối đa 366 ngày; hết hạn không còn hiệu lực quyết định,
  gán lại cùng bộ là gia hạn. Gán group lý do/hạn tuỳ chọn. Hàng
  legacy trước V59 (null hạn/lý do) vẫn hiệu lực tới khi admin
  gán lại/thu hồi — không tự hết hạn ngầm, cần rà soát khi vận
  hành.
- **SubjectAttributes thật** (`recordstore` `OrgSubjectAttributes`,
  đặt ở recordstore vì security→recordstore tạo cycle)
  cho data policy GĐ5: `orgUnit` = mã đơn vị org còn active,
  `managerId` = quản lý hiệu lực, `region`/`employeeId`
  (`employeeNumber` thay thế) từ SCIM extension của hồ sơ
  identity; thiếu/inactive/JSON hỏng/org lỗi đều vắng thuộc tính
  (fail-closed). Bean này là mặc định của cổng GĐ5; provider
  riêng của module khác vẫn thắng qua ConditionalOnMissingBean.

Carry-over lát 2: UI duyệt hai người/SoD/lý do-hạn gán (đội C nối
API trên), enforce cổng module dùng `decideSensitive` (đội A),
V59 chưa chạy PostgreSQL thật, rà soát gán trực tiếp legacy
không hạn, seed SoD mặc định theo nghiệp vụ chưa có (tenant tự
cấu hình cặp xung đột).

Đóng finding QA đội D thuộc B (2026-12-24): **D-04** guard admin
cuối xét hiệu lực combined của từng user với mọi group (deny qua
group triệt tiêu allow trực tiếp) + khoá theo tenant (JVM +
khoá hàng DB trong transaction) quanh publish/retire/unassign/
assign/SoD chống race; **D-07** audit thống nhất AUTHORITY cho
draft/publish/yêu cầu-duyệt/duyệt/từ chối/retire/assign/unassign/
SoD/simulate/shadow-compare thủ công (kể cả tự duyệt bị chặn);
**D-09** gán user/group ma bị 400 khi directory có mặt,
`listRoles` hiện bản published đang hiệu lực thay vì draft mới
hơn, `PUT draft?expectedVersion=` chống lost-update 409. Kèm
**D-06**: scope malformed (`type` rỗng có key, `tenant` mang key)
400 thay vì nới thành tenant. Chưa thuộc B: D-01/D-02/D-03/D-05/
D-08 (enforce cổng + contract admin + catalog, đội A/C/integrator).
## Lát 2 UI (2026-12-24, branch hub-rbac2-c-20261224)

Hub Bảo mật → Vai trò, API thật `/api/rbac/**`, không mock:

- **Cấp quản trị / chỉ đọc**: `identity:role:admin` /
  `hub:role:write` / `access-hub` / `admin` ghi;
  `identity:role:view` / `hub:role:read` chỉ đọc + mô phỏng
  (backend `RbacController.requireReader`, ghi vẫn 403
  fail-closed; shadow vẫn chỉ quản trị). Menu/route: cấp đọc chỉ
  thấy section Bảo mật, route không có quyền Xem chuyển về
  section đọc được (`visibleHubSections`/`resolveHubHash`).
- **Ma trận permission** theo catalog thật
  `GET /api/rbac/permissions` (module → resource × action), ô
  chu trình không cấp → cho phép → chặn; grant scope hẹp giữ
  nguyên khi sửa ô tenant. Thay ma trận màn hình cũ (map mất
  mát nhiều màn hình trùng một permission).
- **Gán user/group** (scope tenant ở UI; gán scope hẹp hiện
  danh sách và không bị xoá khi lưu).
- **Lịch sử version/diff/rollback**: `GET roles/{key}/versions`,
  diff grant thêm/bỏ so với version trước, người tạo/phát hành,
  hash rút gọn; rollback = nháp từ định nghĩa cũ + phát hành
  (version mới, lịch sử giữ nguyên).
- **Mô phỏng kiểm tra quyền**: `POST /api/rbac/simulate` +
  `effective-permissions` (engine thật), hiện quyết định, vai
  khớp, giải thích, quyền hiệu lực và menu thấy/ẩn theo quyền
  Xem.
- **Duyệt hai người / step-up hiển thị**: thêm permission nhạy
  cảm (`identity:role:admin`, `identity:provider:admin`,
  `governance:policy:admin`, `hub:secret:write`,
  `hub:oauth:write`, `audit:log:export`, mọi `*:admin`) so với
  bản đang hiệu lực → tag "Duyệt hai người: Cần" + xác nhận khi
  lưu; trạng thái step-up thật từ
  `GET /api/identity/access/step-up-policy` (không đọc được thì
  "Chưa rõ"); lịch sử hiện người tạo ≠ người phát hành.
- VI/EN đầy đủ key mới; mobile 390: tab cuộn ngang, ma trận
  cuộn ngang trong khung, cột xếp dọc.

Carry-over lát 2: backend **chưa enforce** duyệt hai người /
step-up khi publish role (UI hiển thị + xác nhận, chưa chặn);
enforce menu runtime theo effective-permissions RBAC chưa nối
HubShell (menu hiện theo group/permission mang trong danh tính,
mô phỏng hiện menu ẩn theo quyền hiệu lực); gán scope hẹp chưa
sửa được ở UI (chỉ hiện + giữ nguyên); seed role hệ thống và
bật enforce từng module vẫn là lát sau như trên.

Đóng phần UI của QA D (D-03/D-09, 2026-12-24): xoá hẳn map
màn hình chồng chéo `SCREEN_PERMISSIONS`/`permissionsFromGrants`
và mô phỏng frontend `simulateUser` (bỏ deny); ma trận theo
catalog thật, `updateRole` ghi nguyên grants nên deny/scope/
wildcard không mất khi lưu, grant wildcard/scope hẹp hiện mục
riêng để gỡ chủ động, ô ma trận ghi đè grant cụ thể không xoá
wildcard; `listRoles` ở UI ưu tiên bản published, draft chờ chỉ
gắn nhãn; tạo vai chặn trùng slug, lưu kiểm tra version
published đã đổi thì tải lại thay vì ghi đè (backend
`expectedVersion` vẫn carry-over). Phần backend của D-03
(catalog permission Hub 4 segment) và D-09 (ghost assign,
expectedVersion phía server) không thuộc lát UI này.

## Lát 2 integrator (2026-12-24, merge A+B+C)

Merge `hub-rbac2-a-20261224` (enforce/seed/F-01) +
`hub-rbac2-b-20261224` (SoD/step-up/duyệt hai người/hạn gán/
SubjectAttributes; migration V60 đánh lại **V59**, số trống kế
tiếp sau V58) + `hub-rbac2-c-20261224` (UI vai trò) trên main
`8e2c3c93`. Giải xung đột giữ cả hai phía: cổng quản trị hợp
nhất (`hub:role:read`/`identity:role:view` đọc,
`hub:role:write`/`access-hub`/`admin`/assignment ghi, shadow chỉ
quản trị), khoá tenant giữ qua commit + khoá hàng DB, guard
admin cuối xét membership thật và khi không có membership xét
thêm mọi group mang deny admin, `expectedVersion` nhận cả tham
số B lẫn trong định nghĩa A, insert assignment lấy generated
key cột `id` trên PostgreSQL.

Nối chéo sau merge: UI gọi API B thật — publish nhạy cảm 202
hiện chờ duyệt + danh sách phê duyệt/từ chối, gán trực tiếp
user bắt buộc lý do + hạn ở UI, `expectedVersion` khi lưu/
rollback/tạo, cờ `sensitive` từ catalog thật; cổng enforce bề
mặt gọi `decideSensitive` cho permission nhạy cảm (counterpart
chưa biết ở cổng chung nên truyền null — luồng duyệt của từng
module có người tạo/yêu cầu cần tự gọi kèm counterpart, ghi
carry-over). Harness QA đội D chỉnh cho API B (duyệt hai người
khi setup, reason/expiresAt, seed hồ sơ org + canonical
group/member; oracle không nới) đạt 71/71.

Carry-over còn lại: counterpart cho SoD động ở luồng duyệt
từng module; gán group legacy (`access-hub`…) qua UI bị chặn
khi canonical group chưa tồn tại trong directory (seed hệ
thống đi đường store riêng nên không ảnh hưởng); rà soát gán
trực tiếp legacy không hạn trước V59; seed SoD mặc định theo
nghiệp vụ; endpoint ngoài các prefix enforce (identity admin,
SLA, channel) và governance app-role riêng; menu runtime theo
effective-permissions chưa nối HubShell; gán scope hẹp chưa
sửa được ở UI.
