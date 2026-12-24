# Directory đa tenant thật — trạng thái (2026-12-24)

## Kết luận

- **Trước:** `directoryType` theo tenant chỉ chọn *loại* provider
  singleton; cấu hình kết nối (Keycloak base/realm/credential, Okta,
  Entra, WSO2, Cognito…) là global một bộ. Tenant B khai
  `directoryType=keycloak` sẽ nhận user/group/role của realm global
  (tenant A) trong picker và bị sync đóng dấu thành tenant B —
  fail-open cách ly tenant. Đã quan sát ở staging Keycloak
  single-tenant 2026-12-23.
- **Sau:** mỗi tenant có provider OIDC riêng (registry sẵn có:
  discovery theo email domain/org handle/tenant, Bearer theo issuer,
  BFF login/callback/refresh theo tenant, token tenant ≠ provider
  tenant → 403) **và** directory connection riêng trong cùng cấu
  hình provider của tenant (`directory*` fields). Thiếu cấu hình
  riêng → fail-closed, không bao giờ phục vụ directory global cho
  tenant khác.

## Cơ chế

- `TenantDirectoryResolver` (identity/directory): tenant có DB
  provider config + `directoryType` external + connection config đủ
  theo loại → dựng provider instance riêng cho tenant đó. Env/global
  directory chỉ phục vụ đúng tenant cấu hình
  (`spike.identity.directory.tenant-id`). Tenant không khai directory
  → local/config của chính tenant đó. SCIM read model vốn lưu theo
  tenant + provisioner bound theo tenant nên đọc theo tenant là an
  toàn.
- Connection config theo loại (admin UI mục Nâng cao → "Kết nối danh
  bạ của tenant", hoặc JSON provider settings):
  - keycloak: `directoryBaseUrl` + `directoryRealm` +
    (`directoryClientId`+`directoryClientSecretRef` |
    `directoryUsername`+`directoryPasswordRef`)
  - okta: `directoryBaseUrl` + `directoryApiTokenRef`
  - wso2-scim: `directoryBaseUrl` + (`directoryApiTokenRef` |
    `directoryTokenUrl`+`directoryClientId`+`directoryClientSecretRef`)
  - microsoft-graph: `directoryRealm` (= Entra tenant) +
    `directoryClientId` + `directoryClientSecretRef`
    (`directoryBaseUrl`/`directoryTokenUrl` tuỳ chọn)
  - cognito: `directoryRegion` + `directoryUserPoolId` +
    `directoryAccessKeyRef` + `directorySecretKeyRef` (không dùng
    default chain của operator cho tenant)
  - ldap: **chưa mô hình hoá** connection riêng (bind/base/filter) →
    fail-closed ngoài tenant global, không chia sẻ LDAP global.
- Secret của tenant là `secret://<name>` và resolve dưới binding
  operator đăng ký cho đúng (tenant, purpose `identity-directory`,
  destination chính xác), ví dụ:
  `spike.secrets.bindings.<tenant>.identity-directory.<name>.ref=secret://env/<ENV>`
  + `.destinations=https://idp.example:443`. Không binding → không
  resolve (ngoài dev). DirectoryHttp tenant-scoped có token cache
  riêng; picker cache key gồm fingerprint tenant+endpoint+realm+
  client+secret-ref (không chứa giá trị secret).
- Fail-closed các lớp: admin save/test/activate trả 422 nếu tenant
  ngoài global khai directory external mà thiếu connection riêng;
  picker trả rỗng (không seed, không directory tenant khác) khi cấu
  hình sai/provider lỗi ở tenant đã cấu hình riêng; sync
  `runTenant` ném lỗi, `runAllTenants` ghi run FAILED cho tenant đó
  và tiếp tục tenant khác; snapshot sync bị huỷ toàn bộ nếu bất kỳ
  user/group/role nào đóng dấu tenant khác tenant của run; picker
  lọc bỏ entry sai tenant.
- JSON settings cũ (không có `directory*`) vẫn đọc được (field null).

## Bootstrap tenant mới (giới hạn đã biết)

Admin API cấu hình provider theo tenant của người gọi đã xác thực;
chưa có platform-admin cross-tenant onboarding endpoint. Tenant đầu
tiên dùng env config; tenant tiếp theo cần operator seed dòng
`identity_provider_config` (active_json) + đăng ký secret bindings,
sau đó admin của tenant đó tự quản qua UI/API. Đây là quyết định
vận hành hiện tại, không phải parity đã quan sát.

## Bằng chứng (2026-12-24, EC2 dùng chung, cổng riêng)

- Unit: `TenantDirectoryIsolationTest` 5/5 (refuse global, hai realm
  cách ly + secret context tenant-bound, picker fail-closed, LDAP
  fail-closed, JSON cũ). Test identity liên quan 41/41
  (Directory/Adapters/SyncEngine/P0FailClosed/AdminHttp/SCIM/OIDC).
- Thật: Keycloak 26.3 hai realm `realm-a`/`realm-b` + app
  prod+postgres (cổng 18121/18122/18123, không đụng stack chung):
  13/13 PASS — `/me` đúng tenant hai phía, spoof header bị bỏ qua,
  picker/group chỉ thấy realm của mình (user trùng tên `shared`
  email khác nhau), sync hai tenant SUCCESS users=2, canonical role
  đúng, admin 422 khi bỏ connection riêng, discovery theo domain/
  handle, Bearer rác 401. DB: profile `tenant-a: alice,shared@a` /
  `tenant-b: bob,shared@b` source keycloak; BFF login
  `hint=tenant-b` → 302 realm-b, hint lạ → `IDENTITY_TENANT_NOT_FOUND`.
- Frontend `vite build` PASS.
