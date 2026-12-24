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
