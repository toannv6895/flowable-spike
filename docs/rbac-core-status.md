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

## Lát 2 cứng hoá (2026-12-24, branch hub-rbac2-b-20261224)

Own-decision, migration dự kiến **V60** (integrator đánh lại số):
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
  legacy trước V60 (null hạn/lý do) vẫn hiệu lực tới khi admin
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
V60 chưa chạy PostgreSQL thật, rà soát gán trực tiếp legacy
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
