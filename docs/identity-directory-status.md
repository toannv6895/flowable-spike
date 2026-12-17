# Identity directory P1/P2 — status

Ngày: 2026-12-17. Nguồn: `identity-entra-research.md` (goals/flowable-parity).
Provenance: Entra Graph + LDAP external IDM = Flowable Enterprise (docs);
WSO2 SCIM2 query = chuẩn SCIM, đường directory cho WSO2; SCIM 2.0 server
nhận provisioning = **extension của project, không phải parity Flowable**
(docs Flowable không chứng minh SCIM).

## Đã làm

- `IdentityDirectoryProvider` + 5 provider: `local` (config/seed, fallback),
  `microsoft-graph`, `wso2-scim`, `ldap`, `scim` (đọc read model đã provision).
  Chọn bằng `spike.identity.directory.type`; `IdentityService` (picker API
  cũ) dùng provider ngoài cho tenant cấu hình, cache TTL
  (`cache-ttl-seconds`, mặc định 300), lỗi/rỗng → fallback local + log
  `DIRECTORY_FALLBACK`/`DIRECTORY_EMPTY`. User item thêm
  `department/jobTitle/active/source` (field cũ giữ nguyên).
- Entra Graph: client credentials (scope `https://graph.microsoft.com/.default`,
  token cache theo expires_in), `@odata.nextLink` paging, `$select`
  id/UPN/displayName/mail/department/jobTitle/companyName/accountEnabled,
  manager qua `/users/{id}/manager`, groups + transitiveMembers (group key =
  displayName), base filter `entra.user-filter/group-filter`, base group
  `entra.base-group-id` (transitive members), `entra.user-id-attribute`
  = userPrincipalName|id. HTTP qua seam `HttpTransport` sẵn có (fake trong test).
- WSO2 SCIM2 query: `GET {base-url}/Users|Groups` startIndex/count paging,
  map userName/externalId/displayName/emails/title/active/groups +
  enterprise extension department/manager; auth client credentials
  (scope mặc định `internal_user_mgt_view internal_group_mgt_view`) hoặc
  bearer `secret://`. Base URL tenant: `https://host:9443/t/<tenant>/scim2`.
- LDAP/AD qua JDK JNDI (không thêm dependency): LDAPS bắt buộc
  (`ldap.allow-plain=true` chỉ cho test local), simple bind
  `secret://` password, user/group base DN + filter + attribute mapping
  cấu hình được, member/memberOf, nested group closure cycle-safe,
  AD `userAccountControl` bit ACCOUNTDISABLE → active=false.
- Cache TTL + `DirectorySyncService`: upsert Org `UserProfile` theo
  (tenant, externalId) → (tenant, userId); field mới
  `externalId/source/department/jobTitle/lastSyncAt` (+ active/manager sẵn có);
  manager external id resolve sang business id trong batch/DB; user biến mất
  khỏi nguồn → tombstone `active=false` (không xoá, giữ lịch sử task).
  Lịch sync `sync.enabled` + `sync.interval-ms` (mặc định tắt/1h), log
  `DIRECTORY_SYNC`. Position/authority/delegate vẫn quản trị local.
- SCIM 2.0 server `/scim/v2`: Users/Groups CRUD + PUT + PATCH
  (active/displayName/title/department/members add/remove/replace, kể cả
  `members[value eq "..."]`), filter eq/co/sw/pr + `and`, paging
  startIndex/count (cap `scim.max-page-size`), ServiceProviderConfig /
  Schemas / ResourceTypes (+ by-id), `application/scim+json`, error envelope
  RFC 7644, meta version/ETag dạng `W/"..."`. User → UserProfile
  (source=scim, enterprise department/manager), group → bảng
  `identity_scim_group(+member)`. DELETE user = tombstone. Bearer
  provisioner token `secret://`, so sánh SHA-256 constant-time; tenant cố
  định theo `scim.tenant-id` (blank = `directory.tenant-id`); audit
  `SCIM_AUDIT action=... tenant=... id=... result=...`. Tắt mặc định
  (`scim.enabled=false` → 404).

## Cấu hình (integrator thêm vào application.properties — file này không sửa ở batch này)

```properties
spike.identity.directory.type=local|microsoft-graph|wso2-scim|ldap|scim
spike.identity.directory.tenant-id=default
spike.identity.directory.cache-ttl-seconds=300
# Entra: entra.tenant-id/client-id/client-secret-ref=secret://.../user-filter/group-filter/base-group-id/user-id-attribute
# WSO2:  wso2.base-url/token-url/client-id/client-secret-ref=secret://...  (hoặc wso2.bearer-token-ref)
# LDAP:  ldap.url=ldaps://.../bind-dn/bind-password-ref=secret://.../user-base-dn/user-filter/group-base-dn/group-filter/*-attribute
spike.identity.directory.sync.enabled=false
spike.identity.directory.sync.interval-ms=3600000
spike.identity.directory.scim.enabled=false
spike.identity.directory.scim.provisioner-token-ref=secret://scim-provisioner-token
spike.identity.directory.scim.tenant-id=
```

Secret thật đặt theo cơ chế SecretResolver sẵn có (`sr.secrets.<name>` /
env `SR_SECRET_<NAME>`); config chỉ chứa `secret://` reference — code từ
chối raw secret.

## ⚠️ Việc integrator bắt buộc làm (ngoài ownership batch này)

1. **Security permit SCIM**: filter chain phải permit **`/scim/v2/**`**
   (Users, Groups, ServiceProviderConfig, Schemas, ResourceTypes) ở cả
   dev-header lẫn oidc mode — bearer provisioner token trong `ScimService`
   là cổng auth. Không permit thì oidc mode trả 401 trước khi tới SCIM.
2. Thêm block properties trên (mặc định an toàn: type=local, sync/scim tắt
   nên không thêm cũng chạy như cũ).
3. Frontend picker: item user có thêm department/jobTitle/active/source —
   hiển thị tuỳ chọn, không bắt buộc.

## Partial / chưa làm (honest)

- Chưa test với Entra tenant / WSO2 / LDAP thật — chỉ fake HTTP/LDAP seam.
  Graph `$filter` một số thuộc tính cần `ConsistencyLevel: eventual` +
  `$count=true` (chưa gửi); group displayName trùng nhau sẽ gộp key —
  cần bảng map objectId→group key ổn định như research khuyến nghị.
- Manager Graph gọi 1 request/user (N+1, có cache TTL giảm tải); chưa delta
  query/change notification; chưa rate-limit/backoff/circuit breaker riêng
  (429 → fallback local).
- LDAP: chưa paging (RFC 2696), AD member range retrieval
  (`member;range=0-1499`), StartTLS, SASL/Kerberos bind, referral đã follow.
- SCIM: không Bulk, không sort, filter chỉ subset eq/co/sw/pr+and (không
  or/not/phức hợp), không `attributes`/`excludedAttributes` projection,
  ETag chỉ phát ra chưa enforce If-Match, một provisioner token/tenant
  (chưa nhiều IdP), WSO2 custom extension schema chưa map, deprovision
  chưa tự reassign task / revoke session (chỉ tombstone + active=false).
- Org `UserView` API chưa expose externalId/source/department/jobTitle/
  lastSyncAt (ngoài ownership; dữ liệu đã có trong DB).
- Group membership sync vào candidate-group runtime chưa nối — picker đọc
  trực tiếp provider/cache; sync chỉ ghi UserProfile.

## Test

`IdentityDirectoryTest` (6) + `ScimProvisioningTest` (3): fake HTTP
Entra paging/manager/groups/disabled, WSO2 paging/mapping, LDAP nested
group/manager/disabled, sync upsert+manager resolve+tombstone, fallback
local, cache TTL; SCIM auth 401, discovery, user CRUD/PATCH active/filter/
paging/tombstone, group CRUD/PATCH members. Chạy:
`mvn -o test -Dtest=IdentityDirectoryTest,ScimProvisioningTest`.
