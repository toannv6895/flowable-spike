# Identity Batch4 — Should còn lại (2026-12-17, sau dev cf41d89)

Provenance: Entra Graph/LDAP external IDM + OIDC preset = Flowable
Enterprise (docs). App group/role local, deprovision policy, token
propagation, MFA step-up, SAML depth, denylist, OOO = extension của
project, không claim parity khi docs Flowable không chứng minh.

## Đã triển khai

- **App group/role**: CRUD local (`source=local-app`, sync không ghi đè)
  trên canonical read-model, members overlay, role→permission
  (`identity_app_role_permission`), effective permissions; synced group
  chỉ sửa members/permissions, displayName IdP-owned, không xoá local.
  Organization → tab **Groups/Roles**. externalId→key giữ GroupMapping
  (Batch3); **department→OrgUnit** mapping API/UI + apply vào profile.
  API `/api/identity/access/groups|department-mappings`.
- **Deprovision policy** theo app/tenant: `POOL|MANAGER|INCIDENT`,
  fallback delegate/position/manager (bỏ inactive/self), notify qua
  notification queue, incident record khi INCIDENT (giữ assignee).
  Wire vào `IdentitySyncEngine.deprovision` (BPMN category=appKey,
  CMMN theo tenant policy). **Bearer denylist** (JTI/SUBJECT/TOKEN,
  hash SHA-256, expiry) check ở JWT bridge + opaque filter;
  deprovision tự deny subject. **Introspection cache** 60s theo token
  hash, denylist thắng cache.
- **Token propagation**: AuthProfile `propagationMode`
  NONE|ON_BEHALF_OF|TOKEN_EXCHANGE|PASSTHROUGH + `audience` +
  `tokenExchangeUrl`, scope sẵn có. OBO = jwt-bearer assertion,
  exchange = RFC 8693 subject_token. User token từ BFF session/Bearer
  qua `CurrentUserContext` (filter set/clear), chỉ gửi tới token
  endpoint cấu hình, cache key hash, không log/return. Form datasource
  override qua parameters `_propagationMode/_audience/_scope` (strip
  khỏi inputs). UI DefinitionEditor Propagation/Audience/Exchange URL.
- **MFA step-up**: acr/amr/auth_time từ claim → session (persist DB)
  + Bearer mapped identity; policy theo tenant (enabled, required
  acr/amr, max auth age, actions, authority threshold); guard gắn
  deploy package + identity activate; `GET /api/identity/step-up`
  redirect IdP `acr_values + prompt=login + max_age=0`. Policy tắt
  mặc định; dev-header/system không enforce (không có MFA context).
- **SAML depth**: EncryptedAssertion decrypt JDK JCE (AES-GCM/CBC +
  RSA-OAEP/PKCS1, SP private key secret://file), vẫn validate
  signature/Conditions/audience sau decrypt; `require-encrypted-assertion`;
  NameID format allowlist, transient bắt buộc user-attribute;
  metadata import preview/import/apply (entityID/SSO/SLO/certs/
  NameID formats, fingerprint+expiry, cert rotation nhiều cert),
  preset adfs/okta/wso2/entra/keycloak/generic, JIT optional
  (`jit-enabled`, tắt = user chưa provision bị 403), login UI nút SAML
  khi SP enabled. Apply metadata là in-memory; restart cần env/secret.
- **Logout**: front-channel `GET /front-channel-logout?iss&sid` xoá
  session theo sid; POST logout revoke refresh+access token
  (RFC 7009, best-effort) + trả `frontChannelUrls` (frontend iframe);
  **GET /logout = 405** (bỏ CSRF logout), POST+CSRF giữ nguyên.
- **Form picker**: `/api/identity/users|groups?q&page&size&orgUnit&
  position&group&activeOnly` server search/paging, badge
  org/position/OOO/inactive, delegate khi OOO; frontend picker
  debounce 300ms, size 20, load-more, filterOption=false.
- **Identity admin depth**: dry-run login/claim preview
  (`POST /admin/provider/dry-run`, không tạo session, effective
  permissions + warnings), config diff (`POST /diff`, hiện Δ fields),
  directory+sync schedule UI/API (`/access/sync-schedule`, engine
  scheduled tick đọc DB schedule due trước env fallback).
- **Availability/OOO**: `org_user_availability` delegate theo lịch,
  auto-delegate trong org routing (ưu tiên trước delegate rule, cycle/
  inactive degrade), UI Organization → Groups/Roles card OOO.
  `UserPosition`/`OrgUnit` thêm `validFrom/validTo` + `activeAt`,
  routing/picker/userView tôn trọng cửa sổ; Org API unit valid window,
  user `positionValidFrom/To`.

## Partial / BLOCKED (trung thực)

- Real IdP re-verify (Entra OBO, token exchange, MFA acr, SAML
  encrypted từ ADFS/Okta, front-channel): **BLOCKED** — không có
  credential transient trong context batch này; fake-seam/unit test PASS.
- Step-up guard gắn deploy package, package rollback (action
  `rollback`, alias từ `deploy` cho policy cũ), identity activate,
  identity rollback (action `identity-rollback`, alias từ
  `identity-config`) và deprovision-policy; PUT step-up-policy với
  action lạ trả 400 (STEPUP R1, 2026-12-22). Modeling deploy lẻ
  (BPMN/CMMN/DMN), authority-large runtime (policy evaluate hỗ trợ
  amount/threshold) và token-propagation chưa gắn guard — residual
  riêng, chưa có call-site/oracle chốt.
- SAML metadata apply in-memory; EncryptedID riêng (ngoài
  EncryptedAssertion) chưa hỗ trợ; CBC/GCM + RSA transport như trên,
  EC key transport (ECDH-ES) chưa.
- Deprovision appKey BPMN lấy từ task category; CMMN chưa có appKey
  nên theo tenant policy.
- Token propagation cần user token trong context: engine job/system
  execution không có user token → 401 rõ ràng thay vì fallback im lặng.

## Test

`IdentityBatch4Test` (7): group/role/permission/dept, policy/step-up/
denylist/schedule, OOO/picker/logout, dry-run/diff, SAML metadata,
SAML encrypted decrypt, OBO/exchange/passthrough.

Verify 2026-12-17: full `mvn -o test` **368 run / 0 fail / 0 error /
6 skipped** (Batch4 7/7); vitest **250/250** (23 files); `npm run build`
+ `tsc --noEmit` PASS (chunk-size warning only). Browser Chromium thật
(backend 18082 + Vite 15173, identity admin): Organization →
Groups/Roles (Groups/Roles + Department→Unit + OOO cards) và Design →
Identity (Dry-run/Deprovision/step-up/sync/SAML) render đúng, không
pageerror (3× 404 resource phụ). Screenshot local
`docs/evidence-identity-batch4/` (PNG không đẩy qua snapshot UTF-8).
Stack đã dừng, port sạch.
