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
- Chưa SoD tĩnh giữa role, step-up cho permission nhạy cảm,
  duyệt hai người khi publish chạm permission admin, hạn dùng
  cho gán trực tiếp user (lát 4 của research).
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
