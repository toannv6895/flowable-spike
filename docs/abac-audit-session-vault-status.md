# ABAC + Session cluster + Unified audit + Secret vault (batch2, 2026-12-17)

Sau AssignmentTarget (dev `4fbc3c6`). Verify: xem mục cuối (mvn/vitest/
build/browser). Credential transient không ghi/in ở đâu.

## ABAC security policy

- Registry cũ `POST/GET /api/design/security-policies` mở rộng:
  `{key, allowedGroups?, assignmentTargets?, rules?}` — ít nhất một.
  `allowedGroups`/`assignmentTargets` cũ giữ nguyên semantics (áp mọi
  action, tương thích ngược). Policy versioned per tenant như cũ,
  thêm cột `rules_json`.
- Rule: `{effect:"allow|deny", actions:["view|edit|assign|document|
  comment|complete|start|approve|admin"], subject:{AssignmentTarget},
  relation:"owner|assignee|candidate|participant|watcher|initiator|
  managerChain|orgSubtree", orgUnit, position, amountVariable, amount,
  sod, authority}`. Mọi điều kiện có mặt phải khớp (AND). Deny thắng
  cả legacy/admin. Policy có rules mà không allow-rule nào khớp action
  (và không legacy match) → deny action đó. Editor shape cũ
  `{action, target}` vẫn parse được.
  - `managerChain`: caller trong chuỗi quản lý của initiator/assignee/owner.
  - `orgSubtree`: `orgUnit` → caller trong subtree unit đó; relation
    không kèm orgUnit → unit của caller là ancestor-or-self của unit
    initiator/assignee/owner (hoặc caller quản lý unit trên đường lên).
  - `position`: caller giữ position (virtual group `org:position:`).
  - `authority`: effective limit (gồm delegate) ≥ amount
    (`amount` rule, else biến `amountVariable`, else `amount`/`loanAmount`).
  - `sod`: caller ≠ initiator (initiator không rõ → không khớp, fail closed).
  - Subject validate khi save (key không tồn tại → 400); action/relation
    lạ → 400; rule không điều kiện → 400.
- `POST /api/design/security-policies/evaluate`
  `{policyKey, action, resource:{owner,assignee,candidateUsers,
  candidateGroups,participants,watchers,initiator,variables}}`
  → `{allowed, policyKey, action, reason, devBypass}` (có audit).
- Resource context runtime (`AbacResourceService`): owner/assignee/
  candidate/participant/watcher (identity links + biến
  `participantUsers`/`watcherUsers`), initiator (biến
  `initiator`/`srInitiator`, else start user), variables, policy keys
  từ `securityPolicyKey` trong model content/XML của definition hoặc
  biến instance `securityPolicyKey(s)`. Không có policy key =
  không hạn chế ABAC (rule candidate cũ vẫn áp).
- Enforce thật:
  - Work inbox `GET /api/work/tasks`: task bị deny `view` bị ẩn;
    process/case instance lists ẩn instance deny `view`.
  - Claim: enforce `assign` trước candidate check (403
    `SECURITY_POLICY_FORBIDDEN`, policy chưa định nghĩa 422).
  - Comment/document (bề mặt mới, Flowable comment/attachment):
    `GET/POST /api/work/tasks/{id}/comments` (view/comment),
    `GET/POST /api/work/tasks/{id}/documents` (view/document;
    `{name,description,url}` hoặc `{name,contentBase64,contentType}`).
  - Complete: form submit + modeling direct complete enforce
    `complete` (trước authority check); task form GET enforce `view`.
  - Start/trigger/plan cũ đi qua cùng evaluator (action
    start/edit), resource rỗng.
  - Dev/system bypass giữ nguyên: caller không groups + policy chỉ
    legacy-groups, hoặc caller không user không groups → warning.
    Caller có user + policy có target/rules → check thật.
- UI: `SecurityPolicyEditor` ít chữ — action select
  (view/edit/assign/document/comment/complete/start), allow/deny,
  relation select, SoD/Authority checkbox, amountVariable khi bật
  authority, subject picker optional (relation-only rule được).
  Sync lên registry gửi `rules` (không còn gộp targets mất action).

## Session cluster

- `ClusterSessionStore`: BFF session + OIDC pending login + SAML
  replay (issued request + consumed assertion) chuyển JDBC DB store
  (`bff_session`, `oidc_pending_login`, `saml_replay`), mặc định
  `spike.identity.session.store=jdbc`. `memory` = single-node cũ
  (unit test/manual). `redis` = config seam: chọn mà không có Redis
  client thì fail fast rõ ràng, không âm thầm fallback memory
  (chưa bundle Redis client — partial).
- Id (cookie/state/assertion) lưu SHA-256 hash làm PK; token/verifier/
  nonce AES-GCM khi có `spike.identity.session.encryption-key-ref`
  (secret:// mọi scheme) hoặc env `SESSION_ENCRYPTION_KEY`; không có
  key thì cột token plain (partial, ghi rõ — clustered production
  phải set key).
- Revoke đa node qua DB: logout, back-channel logout (sid/sub), SAML
  SLO, deprovision (user/subject) đều delete row dùng chung.
  Pending state consume một lần; assertion replay check atomic theo
  unique key. Expiry: find/consume tự evict + scheduled cleanup
  `spike.identity.session.cleanup-ms` (mặc định 300000).
- API `BffSessionService`/`OidcClientService`/`SamlReplayCache` giữ
  nguyên; constructor cũ (memory) giữ cho test.

## Unified audit

- Bảng `unified_audit` (tenant, category, action, actorType
  USER|SYSTEM|ASYNC, actor, resourceType/Id, outcome
  ALLOW|DENY|SUCCESS|FAILURE, detail đã redact credential-looking
  assignment, createdAt). Ghi transaction riêng (deny rollback vẫn
  còn row), lỗi ghi audit không phá business action.
- Nguồn đã gắn: LOGIN/LOGOUT/DENIED (OIDC callback fail, SAML),
  CONFIG (identity provider save/test/activate/rollback, security
  policy save, audit export), SYNC + DEPROVISION (async actor),
  RESOLVE (assignment runtime resolve), AUTHORITY (complete check
  allow/deny), ABAC (allow) / DENIED (deny + policy undefined).
  Bảng audit cũ (assignment/identity-admin) giữ nguyên.
- API: `GET /api/audit?category=&actor=&action=&resourceType=&
  resourceId=&outcome=&from=&to=&limit=&offset=` → `{items,categories}`;
  `GET /api/audit/export?format=csv|json` (cùng filter, cap 10000).
  Tenant isolation theo caller tenant; quyền `admin` /
  `access-identity-admin` / `access-hub` (dev/system rỗng qua như
  module khác), còn lại 403.
- UI: `AuditPanel` ít chữ trong Identity admin (category select,
  actor/action search, reload icon, export CSV/JSON icon, bảng gọn,
  detail ở tooltip) thay block audit cũ.

## Secret vault

- `PlatformSecretResolver` schemes rõ:
  - `secret://name` — legacy config `sr.secrets.<name>` /
    `spike.secrets.values.<name>` / env `SR_SECRET_<NAME>` trước;
    vắng mặt thì fallthrough store đã bật (Vault → AWS → Azure).
  - `secret://env/ENV_NAME`
  - `secret://vault/<path>[#field]` — Vault KV v2
    `GET /v1/<mount>/data/<path>`, header `X-Vault-Token`
    (+ namespace), field mặc định `value`/string field đầu.
  - `secret://aws/<name>[#field]` — AWS Secrets Manager
    GetSecretValue, SigV4 ký tay qua HTTPS (không thêm SDK),
    SecretString JSON field hoặc raw.
  - `secret://azure/<name>` — Azure Key Vault
    `GET /secrets/<name>?api-version=7.4`, bearer từ access-token ref
    hoặc client-credentials (token cache theo expiry).
- Config `spike.secrets.*` (vault/aws/azure enabled + endpoint/region/
  vault-url...). Bootstrap credential chỉ env name hoặc secret://
  reference — plain value bị reject. Plain secret (không phải
  secret://) bị reject ở resolver.
- Cache TTL `spike.secrets.cache-ttl-seconds` (mặc định 300) cho
  external store; rotation = hết TTL hoặc `invalidate(ref)`.
  Metadata source/version trả qua `resolve()` (không lộ value qua API).
- Tích hợp: Service Registry `SecretResolver`, Event
  `EventSecretResolver`, Notification `NotificationSecretResolver`,
  SAML `SamlCredentialLoader` đều delegate external scheme/fallback,
  legacy precedence per-module giữ nguyên.
- Chưa chứng minh dây thật tới Vault/AWS/Azure trong sandbox
  (không có endpoint/credential thật): verify bằng fake HTTP seam
  (header SigV4/token/parse/cache/rotation). BLOCKED cho live store.

## Partial / chưa làm

- Redis session store: config seam fail-fast, chưa có client/runtime.
- Token column plain khi không set session encryption key.
- ABAC: scope form process/case submit chưa enforce `edit` (task
  complete/view đã); simulation complete không enforce (mô phỏng).
  Participant/watcher từ identity link type participant/watcher +
  biến; chưa có UI quản lý participant/watcher.
- Audit: chưa retention/partition; export cap 10000; denied từ các
  module khác (permission 403 chung) chưa gắn hết, chỉ các nguồn trên.
- Secret: Vault AppRole/K8s auth chưa có (token only); AWS IAM role
  qua metadata chưa có (access key ref/env); Azure managed identity
  qua access-token ref sidecar.

## Verify

- Backend test mới `AbacAuditSessionVaultTest` 5 tests: ABAC
  relation/authority/SoD/deny/legacy, Work view/claim/comment/document,
  audit query/export/tenant/403, session/pending/replay JDBC,
  vault/aws/azure/env/cache-rotation bằng fake transport.
- Full `mvn test`: **348 run / 0 fail / 0 error / 6 skipped**
  (trước thay đổi JsonIgnore/CSS; targeted `AbacAuditSessionVaultTest`
  chạy lại sau đó 5/5 PASS).
- Frontend: vitest **249/249**, `tsc --noEmit` sạch, `npm run build` OK.
- Browser thật Chromium (backend 18082 + Vite 15173): Design load,
  Identity → Audit panel hiện 3 row thật (CONFIG policy save, ABAC
  complete ALLOW director1, DENIED view outsider), CMMN Diagram →
  Case panel Policy editor thêm rule view/allow/candidate/SoD/
  Authority; JS pageerror 0 (chỉ resource 404 favicon). Screenshot
  `docs/evidence-abac-audit/01..03`. Stack đã dừng, port sạch.
