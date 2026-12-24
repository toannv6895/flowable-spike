# ADR-0004 — Governance consumer của secrets/web (git PR/multi-env)

Ngày: 2026-12-24. Trạng thái: áp dụng trên branch
`hub-gitpr-20261224` (lát 2), integrator đối chiếu khi hợp nhất
3 lát theo design `2026-12-24-hub-oauth-gitpr` §2/D2.

## Bối cảnh

Git https credential injection + GitHub PR provider cần hai
cạnh mới surface→platform: `governance->secrets` (chỉ
`secrets.api.BoundSecretPort`/`SecretContext`/`SecretRefs`,
purpose `GOVERNANCE_GIT`, destination chính xác) và
`governance->web` (chỉ `web.api.EgressGuard`/`EgressPolicy`/
`EgressTarget`/`HttpTransport`/`EgressBlockedException` cho
provider API qua egress OPERATOR + pinned transport). Không
cạnh surface→surface mới, không vòng, không module mới.

## Quyết định

- Consumer mới trong `PORT_CONSUMERS`:
  `BoundSecretPort` ← {secrets, governance} (lát 1 thêm
  serviceregistry/eventregistry khi hợp nhất),
  `SecretContext`/`SecretRefs` thêm governance,
  `HttpTransport` thêm governance.
- Baseline ratchet đo lại trên cây lát 2, ghi checkpoint
  trong `architecture-baseline.txt`.
- Credential chỉ cấp khi host:port trong operator allowlist
  mọi profile; PR đọc live từ provider, không bảng PR.

## Hệ quả / xét lại

Lát 1 mang `BoundSecretPort` consumer SR/Event + OAuth
registry; khi hợp nhất, integrator giữ một bản contract/impl
duy nhất và đo lại baseline trên cây hợp nhất. Trigger xét
lại: provider thứ hai (GitLab) hoặc multi-env xuyên instance.
