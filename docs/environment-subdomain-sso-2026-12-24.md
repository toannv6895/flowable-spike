# Môi trường triển khai: subdomain + SSO theo môi trường

Ngày: 2026-12-24 · Branch: `hub-env-sso-20261224` trên main
`0620d87b` · Nhãn: **own-decision** (demo Hub/Inspect 404/403,
không có observed parity để đối chiếu).

## Đã làm

- Registry môi trường trong module `identity` (không module mới,
  không cạnh dependency mới): bảng `deployment_environment`
  (migration V57, integrator đánh số lại nếu V57 bị branch song
  song chiếm), khóa (tenant, envKey), host
  `<hostPrefix>.<baseDomain>` duy nhất xuyên tenant.
  dev/test/prod là preset theo envKey; envKey tùy chỉnh được,
  `prod` luôn production.
- Resolve host fail-closed: `spike.environment.host-routing`
  = `auto` (mặc định; bật khi có ≥1 môi trường enabled, từ đó
  host lạ bị 403 `IDENTITY_ENV_HOST_UNKNOWN`), `on` (luôn fail
  closed), `off` (bypass khẩn cấp của operator, không dùng khi
  đã có registry). Môi trường disabled: 403
  `IDENTITY_ENV_DISABLED`. Loopback chỉ bypass ở profile
  dev/test/local. `/actuator/health` luôn qua cho load balancer.
- Banner: `GET /api/identity/environment/current` (public, chỉ
  envKey/displayName/host/production) + pill trên topbar
  (dev teal, test hổ phách, prod đỏ).
- OIDC theo môi trường: issuer, clientId, redirectUri (host phải
  đúng host của môi trường), scopes (bắt buộc `openid`),
  audience, role mapping (nhóm IdP → nhóm nền tảng, chỉ trong
  môi trường đó), accessGroups, adminGroups. Client secret
  **write-only**: ghi vào tenant secret store
  (`env-<envKey>-oidc-client-secret`), row chỉ giữ
  `secret://` reference, API chỉ trả `clientSecretConfigured`.
  Secret store chưa bật (chưa cấu hình encryption key) thì từ
  chối lưu secret, không lưu plain.
- Test connection: `POST .../environments/{envKey}/test` đọc
  discovery document qua EgressGuard (operator policy), kiểm
  issuer khớp và đủ authorization/token/jwks endpoint; không
  gửi secret. Kết quả lưu `lastTest`.
- Ràng buộc token theo môi trường: bearer token có iss/aud
  không khớp môi trường của host bị 401
  `IDENTITY_ENV_TOKEN_MISMATCH` trước bước validate chữ ký;
  validate chữ ký/expiry/issuer/audience vẫn do multi-issuer
  decoder hiện có đảm nhiệm.
- Quyền theo môi trường: tenant của caller phải đúng tenant của
  môi trường (403 `IDENTITY_ENV_TENANT_MISMATCH`), accessGroups
  (nếu đặt) chặn vào môi trường, adminGroups (nếu đặt) thu hẹp
  quyền sửa/xóa/test môi trường đó kể cả với identity admin.
  Role mapping mở rộng X-Groups cho downstream.
- Admin UI tối thiểu trong panel Danh tính: danh sách + form +
  kiểm tra kết nối + xóa; i18n VI/EN.

## Chưa làm / giới hạn (partial)

- Login BFF chưa ràng buộc theo môi trường khi khởi tạo
  (discovery theo tenant hint như cũ); session tạo ra bị ràng
  buộc tenant/nhóm ở mọi request sau đó. Redirect URI theo môi
  trường đã validate nhưng luồng login vẫn dùng provider theo
  tenant của TenantProviderRegistry, chưa chọn client theo
  môi trường.
- Secret write-only đã test bằng unit test; trên stack dev mặc
  định tenant secret store tắt (thiếu
  `spike.secrets.tenant.encryption-key-ref`) nên đường ghi
  secret live chưa chạy — fail-closed đúng thiết kế, operator
  cấu hình key rồi mới dùng.
- Reverse proxy phải forward Host thật và loại bỏ Host loopback
  do client tự đặt ở production; ứng dụng tin Host như được
  trình bày.
- Chưa có DNS/TLS provisioning, chưa promote cấu hình giữa các
  môi trường (governance multi-env là khái niệm khác: môi
  trường đích của app).

## Kiểm chứng

- `EnvironmentSubdomainSsoTest` 9/9: registry dev/test/prod,
  host lạ fail-closed, loopback theo profile, token chéo môi
  trường (iss/aud), chéo tenant, accessGroups, role mapping,
  secret write-only + store tắt từ chối, validation
  redirect/scopes/http issuer, trùng host xuyên tenant 409,
  adminGroups thu hẹp, discovery issuer mismatch, disabled +
  routing off.
- Hồi quy: IdentityAdminHttpTest 1/1, P0IdentityFailClosedTest
  12/12, OidcIdentityHttpTest 8/8, Step7FreezeInventoryTest 5/5
  (mappings 645 → 650).
- `tools/arch/arch-gate` PASS; baseline exact: identity->audit
  8->10, identity->secrets 18->19, identity->web 28->31,
  crossModuleImports 1033->1039, kernelImports 118->120.
- Runtime dev (cổng riêng 18299): đăng ký dev/test/prod qua
  API, current theo Host đúng, host lạ 403, chéo tenant 403,
  cùng tenant 200. Frontend tsc sạch, i18n test 9/9, banner +
  panel admin chụp thật, pageerror 0.
