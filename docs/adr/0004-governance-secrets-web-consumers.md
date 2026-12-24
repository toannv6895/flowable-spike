# ADR-0004 — Consumer mới của secrets/web (Hub OAuth + git PR/multi-env)

Ngày: 2026-12-24. Trạng thái: áp dụng trên cây hợp nhất
integrator (hub-oauth-20261224 `395a7e9` + hub-gitpr-20261224
`9a411b4` + hub-ui-20261224, trên main `c20845b`), theo design
`2026-12-24-hub-oauth-gitpr` §2/D2. Bản gốc trên branch lát 2
chỉ ghi phần governance; bản này là trạng thái hợp nhất.

## Bối cảnh

OAuth client registry + nối caller SR/Event (lát 1) và git https
credential injection + GitHub PR provider + multi-env (lát 2)
cần consumer mới của port platform. Không module mới
(`oauth_client` nằm trong `secrets`), không cạnh
surface→surface mới, không vòng.

## Quyết định

- Một cổng resolve ràng buộc duy nhất
  `secrets.api.BoundSecretPort` + một impl
  `BoundSecretResolver`: `secret://tenant/<name>` chỉ resolve
  qua bản ghi ràng buộc operator/app-admin sở hữu
  (`oauth_client`, git policy/environment) hoặc ngoại lệ
  không-rò-giá-trị của Event (inbound verify, outbound HMAC);
  free-form trong definition designer bị từ chối ở validate và
  fail-closed ở runtime. Scope (tenant/purpose/destination)
  kiểm trước mọi lookup; mọi lỗi cùng một generic
  `SECRET_NOT_FOUND`, không oracle. Giá trị rỗng bị từ chối.
  Fingerprint `tenant:<version>` / `op:<sha256>` (RAM only)
  cho cache invalidation khi rotate.
- Hai cạnh mới duy nhất, surface→platform:
  `governance->secrets` (chỉ `BoundSecretPort`/`SecretContext`/
  `SecretRefs`, purpose `GOVERNANCE_GIT`, destination chính
  xác) và `governance->web` (chỉ `EgressGuard`/`EgressPolicy`/
  `EgressTarget`/`HttpTransport`/`EgressBlockedException` cho
  provider API qua egress OPERATOR + pinned transport).
- `PORT_CONSUMERS` trong `ArchitectureRatchetTest`:
  `BoundSecretPort` ← {secrets, serviceregistry, eventregistry,
  governance}; `OAuthClientAdmin` ← {secrets, hub};
  `OAuthClientRuntime` ← {secrets, serviceregistry};
  `SecretContext`/`SecretRefs`/`HttpTransport` thêm governance.
- Baseline ratchet đo lại trên cây hợp nhất, checkpoint trong
  `architecture-baseline.txt` (crossModuleImports 985,
  moduleEdges 191, apiSurfaceSecrets 8/32, bidirectionalPairs 0).
- Migration liên tục sau main: `V43__oauth_client_registry`,
  `V44__governance_git_pr_multi_env` (đánh số lại khi hợp
  nhất: V38 core GD3, V39-V42 core GD4 trên main c20845b).
- Credential git chỉ cấp khi host:port trong operator
  allowlist mọi profile, kiểm trước khi resolve secret; token
  qua askpass+env, không vào URL/argv/log/audit. PR đọc live
  từ provider (GitHub tối thiểu), không bảng PR, không merge
  endpoint. Multi-env v1 là registry trong cùng deployment,
  không deploy xuyên instance/DB.

## Hệ quả / xét lại

Trigger xét lại: auth-code flow/JWKS/mTLS (tách module auth),
provider thứ hai (GitLab), multi-env xuyên instance, channel
OAuth mode. Tồn dư có tên: access token đã mint không thu hồi
được khi rotate/disable (chỉ chặn mint mới + ngừng phục vụ
cache); git subprocess tự resolve DNS nên rebinding trên host
đã allowlist là tồn dư, allowlist là kiểm soát bù (đã đóng ở
lát B 2026-12-24: resolve một lần + AddressScope + pin
`http.curloptResolve` single-use TTL, xem
docs/governance-status.md); Event
outbound HMAC dùng secret hệ khác làm khoá ký là chữ ký
oracle không rò giá trị, carry-over purpose-binding metadata.
