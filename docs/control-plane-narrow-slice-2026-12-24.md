# Lát hẹp an ninh tenant-scope (2026-12-24)

Phán quyết hội đồng: GO lát hẹp, NO-GO big-bang registry/quota/
billing/break-glass sản phẩm. Không xây `cp_*`, quota, billing.
Nhãn: own-decision; demo Hub 404 nên không mục Hub nào là parity
observed.

## Đã đóng trong lát này (trên RBAC lát 2 + SLA đã vào main)

- F-01 direct API, catalog permission 3+4 segment, guard admin
  cuối hiệu lực + race, scope malformed 400, identity rỗng 403
  kể cả kèm group: RBAC lát 2 (`docs/archive/rbac-core-status.md`).
- Audit quản trị RBAC vào audit thống nhất AUTHORITY (D-07),
  audit deny enforce vào audit chính (nhánh SLA).
- Enforce RBAC theo module Hub/Design/Work/Inspect + SLA
  `sla:sla:view`; ẩn menu SLA theo permission hiệu lực thật
  (deny thắng group legacy), ẩn khu vực Design/Work/Hub/Inspect
  trên menu chính theo permission hiệu lực; không tải được
  permission thì giữ group legacy để không tự khoá, backend
  vẫn là cổng enforce.
- IdentityProfile version hoá trong tenant:
  `GET /api/identity/admin/provider/profile` (admin gate như
  provider) trả version/status/source/contentHash của profile
  đang hiệu lực, client tách login/directory/resource, claim
  mapping, binding môi trường; không trả secret value hay
  secret reference, chỉ `secretConfigured`. Draft/active/
  previous/diff/rollback/dry-run claim preview giữ nguyên ở
  provider API.
- Login theo host: host môi trường đã đăng ký ràng buộc tenant;
  môi trường có login client riêng thì BFF dùng client đó
  (issuer/client/redirect/scopes/audience/secret reference của
  binding, claim mapping kế thừa profile tenant — connection
  theo tenant, môi trường là binding override). Pending login
  gắn tenant + environment (migration V60 additive), callback
  đổi code đúng client đã phát hành, lệch environment bị chặn
  trước token exchange, môi trường mất/tắt thì fail-closed
  không rơi về client mặc định. Hint tenant khác trên host bị
  chặn `IDENTITY_ENV_TENANT_MISMATCH`. Discovery trên host môi
  trường chỉ trả tenant của host.

## Partial / carry-over rõ

- Chưa UI riêng cho IdentityProfile (API + test; panel Danh
  tính hiện provider/environment như cũ).
- Login theo host chưa chạy với IdP thật qua DNS/TLS thật;
  bằng chứng là unit/QA test + stack dev host header. Reverse
  proxy vẫn phải forward Host thật, loại Host loopback giả.
- Refresh token sau login môi trường vẫn resolve theo tenant
  profile; client môi trường khác issuer thì refresh có thể
  fail và buộc đăng nhập lại (fail-closed, chưa nối refresh
  theo environment binding).
- Registry/quota/billing/break-glass sản phẩm: NO-GO, giữ
  runbook tới trigger dissent (tenant trả tiền pool, enforce
  4/4 + audit 100% + isolation test tự động + diễn tập rời hệ).
- Seed tay operator cho tenant mới chưa bị giết bằng onboarding
  API; SubjectAttributes thật đã nối ở RBAC lát 2 B.
