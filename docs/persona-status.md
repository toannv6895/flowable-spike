# Persona (P1, 2026-12-25) — trạng thái

Nhãn: own-decision (demo Hub 404, không có oracle Enterprise cho
persona). Tham khảo: Keycloak impersonation (least-privilege,
audit IMPERSONATE, từ chối đích giữ admin mà người gọi không có —
bài học CVE leo quyền qua impersonate admin). Adopt ngữ nghĩa an
toàn đó; tự tạo phần preview/test-as-user chỉ đọc trên engine
quyết định RBAC hiện có (không tạo phiên/token như Keycloak, vì
mục đích là xem trước ở Design/Hub, không đăng nhập thay).

## Đã xây (branch p1-persona-20261225)

- Binding đặt tên: user / groups / roleKeys / scope / tenant
  (tenant từ danh tính, persona tenant khác 404) + context
  key=value; version hoá + content hash, expectedVersion chống
  lost-update (409), role nêu tên phải có bản published.
- API `/api/rbac/personas`: list/get/versions (cấp đọc),
  PUT/DELETE/test-as-user (cấp quản trị, cùng cổng
  requireAdmin/requireReader của RbacController), preview + diff
  (cấp đọc). Preview trả permission hiệu lực, module nhìn thấy,
  quyết định từng permission hỏi, `readOnly=true`,
  `hypothetical=true` (group/role là giả định mô phỏng, không
  giao membership chuẩn; role chỉ bản published).
- Test-as-user: như preview + hạn ngữ cảnh 15 phút + admin-guard
  (persona giữ `identity:role:admin`/`hub:role:write` mà người
  gọi không admin thì 403), audit mọi save/delete/preview/diff/
  test (kèm actor thật, DENIED khi bị guard chặn).
- UI: Hub → Bảo mật → Persona (cùng gate Vai trò), list + form
  binding + Xem trước / Thử như người dùng / So với bản trước.
- Flyway V68 `rbac_persona` + schema initializer cho dev
  (flyway tắt). Lưu ý merge: branch song song có thể trùng số
  V68, integrator đổi số khi merge.

## Chưa làm / partial

- Chưa gắn persona vào Design preview (form/page theo persona),
  chưa có picker user/group/role (nhập text), chưa step-up riêng
  cho test-as-user persona admin, chưa hết hạn tự động ở client.
- Preview không xét ABAC hàng/trường (data policy), chỉ RBAC bề
  mặt + scope.
