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
