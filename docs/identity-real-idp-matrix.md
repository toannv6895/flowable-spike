# Real-IdP matrix — Batch3 (2026-12-17, sau dev 53c0e7e)

Provenance: Entra Graph/LDAP external IDM + OIDC presets = Flowable
Enterprise (docs). Per-tenant provider routing, group-mapping table,
SCIM server depth, delta adapters = extension của project (không claim
parity khi docs Flowable không chứng minh).

## Trạng thái test

| Vendor | Fake seam | Real IdP | Ghi chú |
|---|---|---|---|
| Entra ID (Graph) | PASS `IdentityBatch3Test`: delta initial/incremental/@removed/410 fallback, $batch manager, duplicate displayName canonical key, overage transitiveMemberOf | **BLOCKED** — không có Entra tenant credential trong context batch này | Cần app registration User.Read.All + Group.Read.All (application), secret qua `secret://` |
| WSO2 / Asgardeo | PASS: SCIM2 query + meta.lastModified delta + 400 fallback; SCIM server WSO2 extension round-trip | **BLOCKED** batch này — credential Asgardeo trước đây không còn trong context (không lưu giá trị); lần test thật 2026-12-17 trước: SCIM Users 19 / Groups 4, OIDC login/refresh/logout PASS | Cấp lại transient qua secret:// để re-verify delta filter trên Asgardeo (có thể không hỗ trợ meta.lastModified → fallback snapshot) |
| AWS Cognito | PASS adapter fake (batch trước) + watermark lastModified | **BLOCKED** batch này — AWS key trước đây không còn trong context; test thật trước: login/refresh/logout + ListUsers/Groups PASS | Cognito không có delta API: incremental = full snapshot fallback (honest) |
| Keycloak | PASS: admin-events incremental + DELETE | **BLOCKED** — không có Keycloak container/credential trong sandbox batch này | Realm phải bật Admin Events; tắt → snapshot fallback tự động |
| Okta | PASS: System Log incremental + delete | **BLOCKED** — không có Okta org/token | Cần SSWS token đọc logs/users/groups; log retention giới hạn cửa sổ delta |
| LDAP / AD | PASS: USN filter seam, nested group, disabled bit | **BLOCKED** — không có LDAP/AD server | JNDI paging RFC2696 + range retrieval chưa test với AD thật; deleted-objects chưa đọc (reconcile tombstone) |
| ADFS (SAML) | PASS fake-IdP SAML (batch trước) | **BLOCKED** — không có ADFS | SAML là own implementation, không phải parity đã chứng minh |

## Đã triển khai (Batch3)

- **Entra overage**: `_claim_names`/`hasGroups` → canonical membership ∪
  Graph `transitiveMemberOf` qua mapping table, cache 5 phút; không
  resolve được thì giữ unprivileged. Groups claim objectId cũng resolve
  qua mapping table (config `group-mappings` vẫn ưu tiên).
- **Mapping table** `identity_group_mapping` (tenant, source,
  externalId → groupKey): auto-create canonical (displayName, trùng thì
  `displayName#shortObjectId`), rename không đổi key, admin sửa/disable
  ở Design → Identity → Group mapping; API
  `GET|PUT /api/identity/admin/group-mappings`.
- **Manager $batch**: 20 sub-request/call, fallback per-user khi batch lỗi.
- **Per-tenant provider**: registry DB active config theo tenant;
  discovery `GET /api/identity/discovery?hint=` + login
  `?hint=email|orgHandle|tenant` (login_hint forwarded), Bearer decode
  theo `iss` (multi-issuer JWKS cache), opaque introspection thử từng
  provider, refresh/logout/back-channel theo tenant của session/token,
  token tenant ≠ provider tenant → 403. Directory source theo tenant
  (`directoryType` trong provider settings) cho picker + sync
  (scheduled chạy mọi tenant có directoryType; manual theo tenant).
  Activate tenant A không còn đổi global config của tenant B.
- **Delta vendor**: Graph delta (users+groups deltaLink JSON watermark,
  @removed → deletion, 410 → full); LDAP uSNChanged filter + paging +
  range; WSO2 SCIM `meta.lastModified gt` (400 → full); Keycloak
  admin-events (403/404 → full); Okta System Log since (400/403 → full);
  Cognito snapshot fallback + watermark. Partial snapshot chỉ thay
  membership của group có mặt (trước đây xoá toàn bộ — đã sửa).
- **SCIM depth**: filter eq/ne/co/sw/ew/gt/lt/ge/le/pr + and/or/not +
  ngoặc + complex value filter; sortBy/sortOrder;
  attributes/excludedAttributes; ETag = hash nội dung, If-Match enforce
  412, If-None-Match 304; Bulk (bulkId ref, failOnErrors, maxOperations);
  `.search`; multi provisioner mỗi token một tenant
  (`spike.identity.directory.scim.provisioners[i].name/token-ref/tenant-id`);
  WSO2 extension `urn:scim:wso2:schema` round-trip, strip `DEFAULT/`.

## Partial / chưa làm (honest)

- Directory credential config vẫn global theo vendor (một Entra tenant/
  một LDAP...): per-tenant chọn *loại* directory, chưa có credential
  riêng từng tenant cho cùng một vendor.
- LDAP incremental: filter USN đúng seam nhưng mapping vẫn đọc lại
  users/groups để expand nested group (chưa tiết kiệm bandwidth thật);
  paging/range chưa verify với AD thật.
- Delta deletion: WSO2/LDAP/Cognito không thấy deletion qua delta —
  daily full reconcile mới tombstone.
- Overage `_claim_sources` endpoint không gọi bằng delegated token
  (không có user token ở claim path) — dùng app Graph + canonical.
- SCIM: chưa cursor pagination, chưa `attributes` lồng sâu từng
  sub-attribute của complex (projection top-level + dotted prefix),
  Bulk chưa transaction rollback (RFC cũng không yêu cầu).
- Real-IdP re-verify toàn bộ hàng trên: BLOCKED như bảng.

## Config mẫu (secret chỉ secret://)

```properties
spike.identity.directory.entra.delta-enabled=true
spike.identity.directory.entra.manager-batch=true
spike.identity.directory.ldap.page-size=500
spike.identity.directory.ldap.usn-attribute=uSNChanged
spike.identity.directory.scim.max-bulk-operations=100
spike.identity.directory.scim.provisioners[0].name=acme-idp
spike.identity.directory.scim.provisioners[0].token-ref=secret://scim-acme
spike.identity.directory.scim.provisioners[0].tenant-id=acme
```
