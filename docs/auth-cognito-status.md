# Auth Cognito — trạng thái 2026-12-22

Olivia chỉ đạo triển khai auth dùng Cognito, tài khoản admin
(username `admin`, mật khẩu do Olivia đặt, không ghi ở đây).

- Pool `orchestrate-dev-auth` (Essentials, ap-southeast-1),
  username sign-in, admin-create only (không self sign-up),
  MFA TOTP tuỳ chọn, `custom:tenant_id` khoá ghi ở app client.
- Domain managed login v2, client confidential BFF
  (code flow + PKCE, scopes openid/profile/email), callback
  CloudFront + localhost 8080/8180.
- 15 group khớp KNOWN_PERMISSIONS + approvers/managers/users.
- Tài khoản test: admin, manager1, operator1, viewer1,
  other-tenant1 (tenant-b), nogroup1. Mật khẩu test nằm trong
  kho local quyền 600 ngoài repo, không commit.
- Bật bằng env: SPIKE_IDENTITY_MODE=oidc, OIDC_PRESET=cognito,
  OIDC_ISSUER_URI, OIDC_CLIENT_ID,
  OIDC_CLIENT_SECRET_REF=secret://env/OIDC_CLIENT_SECRET_VALUE
  (hoặc secret://aws/...), OIDC_REDIRECT_URI,
  OIDC_POST_LOGOUT_REDIRECT_URI, OIDC_DEFAULT_TENANT=default.
  Demo/dev-header tắt khi mode=oidc.
- Verify 2026-12-22 trên EC2 đợt 4: unauthenticated 401,
  /api/identity/login 302 sang managed login Cognito kèm PKCE
  S256, Bearer ID token của 5 vai trò vào /api/identity/me đúng
  user/groups. Lỗi tìm thấy: default-tenant ghi đè claim
  custom:tenant_id làm other-tenant1 rơi về default — đã sửa
  IdentityClaimMapper (claim thắng, default chỉ fallback) +
  regression test OidcBffTest.
- Chi phí: Essentials free 10.000 MAU, hiện $0. Pool bị nuke
  ngoài xoá khoảng 22:00 2026-12-22 cùng resource AWS; tạo lại
  bằng module infra/terraform/modules/cognito + script seed
  user ngoài Terraform (không đưa mật khẩu vào state).
- Managed login branding: UI-army round3 phát hiện trang đăng
  nhập hiện "Login pages unavailable" desktop/mobile dù domain
  ACTIVE và callback/scope đúng — client chưa có branding style
  (console tự gán mặc định, CLI/Terraform không). Đã tạo style
  mặc định Cognito cho client BFF qua
  CreateManagedLoginBranding (UseCognitoProvidedValues) và thêm
  resource aws_cognito_managed_login_branding vào module để
  tạo lại không tái phát. Sau đó đã tuỳ biến teal #0e7490 qua
  UpdateManagedLoginBranding (settings lưu ở báo cáo
  2026-12-22-auth/idp-branding/branding-settings-teal.json;
  tạo lại sau nuke: module tạo style mặc định rồi áp settings
  này bằng update). Tiếng Việt: lang=vi vẫn render tiếng Anh
  (managed login localization không có VI, text không sửa được
  trong branding editor) — muốn VI phải tự dựng trang đăng nhập
  hoặc chờ AWS bổ sung. Logo/tên sản phẩm chưa gắn.
- Chưa làm: nối env vào ECS deploy (phase 2, cần Olivia sẵn
  sàng), directory sync IAM cognito-idp:List* cho task role,
  SES production cho invite/reset.
