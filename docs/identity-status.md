# Identity status

## P1 — OIDC BFF (browser SSO) — implemented, Asgardeo + Cognito real-IdP tested

Generic OIDC, one code path for Entra/Keycloak/Okta/WSO2/Cognito;
presets only set claim/scope defaults (research
`identity-entra-research.md` §4/6.5). Unit tests run against a local
fake IdP; a real WSO2 Asgardeo tenant and a real AWS Cognito user
pool were verified end-to-end on 2026-12-17 (details in Partials
below). Keycloak/WSO2 container and Entra/Okta tenant verification
is still outstanding.

### Flow

- `GET /api/identity/config` (public): mode, preset, `bffLogin`,
  login/logout URLs, CSRF header name. Frontend bootstraps from this.
- `GET /api/identity/login?returnTo=/path`: 302 to the IdP
  authorization endpoint, Authorization Code + PKCE (S256), `state` +
  `nonce` stored server-side (10 min TTL). `returnTo` must be a
  same-site relative path.
- `GET /api/identity/callback?code&state`: code exchange (PKCE
  verifier; client secret via `client_secret_basic` when configured),
  ID-token validation (JWKS signature, issuer, audience = client id,
  expiry, nonce), userinfo merge (subject must match), claim mapping,
  server-side session created, `SPIKE_SESSION` HttpOnly cookie
  (SameSite=Lax default, Secure configurable), 302 back to `returnTo`.
  Failures redirect to `/?identity_error=<code>`.
- `GET /api/identity/me`: effective identity. Session callers also get
  `name/email/authMethod/csrfToken`; Bearer callers get mapped
  roles/allowedFeatures/userDefinitionKey.
- `POST /api/identity/logout` (CSRF-protected): destroys the session,
  returns `{logoutUrl}` = RP-initiated end-session URL with
  `id_token_hint` + post-logout redirect (null if the IdP publishes
  none). `GET /api/identity/logout` destroys + 302s directly
  (logout-CSRF is possible on this GET; impact is only a logout).
- `POST /api/identity/back-channel-logout` (form `logout_token`):
  validates signature/issuer/audience/expiry/`events`
  backchannel-logout/no-`nonce`, destroys sessions by `sid` and/or
  `sub`.
- Bearer API unchanged: JWT resource server; opaque Bearer tokens are
  accepted via RFC 7662 introspection when
  `oidc.opaque-token-introspection=true` (WSO2 opaque type).
- Session requests: identity bridged server-side to
  X-User/X-Tenant/X-Groups (client headers overwritten); mutating
  requests must echo `X-CSRF-Token` from `/me` (403 `IDENTITY_CSRF`),
  exempting public paths, back-channel logout and SAML endpoints.
  Access-token refresh happens server-side on expiry (refresh token
  never reaches the browser; rotation supported); failed/absent
  refresh destroys the session with 401.
- Dev-header mode unchanged (permit-all, editable stand-in in the UI);
  a BFF session cookie, when presented, still bridges + CSRF-checks
  (this is what the SAML login builds on).

### Configuration (`spike.identity.oidc.*`, env in application.properties)

`preset` generic|entra|keycloak|okta|wso2|cognito; `issuer-uri` (copy exactly
from discovery — WSO2 default is `https://<host>:9443/oauth2/token`),
`discovery-uri` override, per-endpoint overrides
(`authorization/token/user-info/end-session/introspection/jwk-set-uri`)
that win over discovery; `client-id`, `client-secret-ref`
(**`secret://` only**, resolved via platform `SecretResolver`
`sr.secrets.*`/`SR_SECRET_*`; plain values fail startup/use),
`redirect-uri`, `post-logout-redirect-uri`, `scopes`, `*-claim`
overrides (blank = preset), `default-tenant`, `group-mappings[...]`
(raw group value/object ID → group key), `tenant-mappings[...]`
(e.g. Entra `tid` → tenant), `opaque-token-introspection`,
`session-cookie-secure/same-site/ttl-seconds`, `refresh-skew-seconds`.

Preset defaults: Entra user=`preferred_username`, tenant=`tid`,
roles=`roles`, scopes +`offline_access`; Keycloak
user=`preferred_username`, roles=`realm_access.roles`; Okta
user=`preferred_username`, scopes +`offline_access`; WSO2
tenant=`org_id`, scopes `openid profile email groups roles`, legacy
`http://wso2.org/claims/role` accepted as roles fallback. Cognito:
user=`cognito:username`, groups=`cognito:groups`,
roles=`cognito:roles`, tenant=`custom:tenant_id` (set
`default-tenant` when the pool has no such attribute), scopes
`openid profile email` (no groups/offline_access scope exists;
refresh token is issued with the code flow). Cognito logout is not
RP-initiated OIDC: the preset builds
`<hosted-ui-domain>/logout?client_id=…&logout_uri=…` (logout_uri must
be a registered sign-out URL), deriving `/logout` from the
authorization endpoint when discovery/override gives no end-session
URI. Generic:
user=`sub`, groups=`groups`, roles=`roles`, tenant=`tenant_id`.

### Claim mapping (`IdentityClaimMapper`, shared by BFF/Bearer/opaque)

BFF claim sources, lowest priority first: access-token JWT claims
(signature/expiry verified, issuer checked; opaque tokens contribute
nothing), userinfo, ID token. WSO2/Asgardeo releases
groups/roles/email as access-token attributes while its ID token and
userinfo carry only sub/org, so the access-token fill is what makes
that shape work; ID-token/userinfo values always win.
Groups + roles merged (`application_roles` is the roles fallback
when `roles` is absent, then the WSO2 legacy role claim);
`GROUP_x` → group `x`, `TENANT_x` → tenant
`x`, `USER_DEFINITION_KEY_x` → `userDefinitionKey` + group
`user-definition-key:x`; leading `/` stripped (Keycloak paths);
`group-mappings` applied to raw and stripped values. Tenant order:
`TENANT_` authority → `tenant-mappings` → `default-tenant` → raw
tenant claim. No user claim = 401 `IDENTITY_USER_MISSING`, no tenant
= 403 `IDENTITY_TENANT_MISSING`, no groups = sentinel (403
downstream, no dev bypass). Entra groups overage (`_claim_names`)
yields no groups + a warning log; resolving it needs the Graph
directory (separate P1).

### BffSessionService (shared with SAML)

`create(user, tenant, groups, name, email, sid, authMethod)` →
`CreatedSession(sessionId, csrfToken)`; `find(id)`,
`destroy(id)`, `destroyBySidOrSubject(sid, subject)` (+ single-arg
form), `bindSubject`, `attachTokens` (OIDC), cookie helpers
(`cookieName/sessionCookieHeader/clearCookieHeader/
sessionIdFromCookieHeader`). `/api/identity/saml/**` is already
permit-all + CSRF-exempt in the security chain.

### Frontend

`frontend/src/api/identitySession.ts` loads config + `/me`, holds the
CSRF token; both central fetch helpers (`api/client.ts`,
`formspike/api.ts` `identityHeaders`/`requestJson`) send it with
same-origin credentials. `IdentityBar`: login icon when oidc +
unauthenticated, read-only name/email/user/tenant/groups + logout
when authenticated, unchanged editable stand-in in dev-header mode.
`App` adopts the session identity and does not persist it over the
dev-header identity in localStorage.

### Tests

`OidcBffTest` (fake IdP behind the `OidcClientService.Transport`
seam — sandbox blocks loopback TCP: discovery, authorize, token
with PKCE + client-secret verification, userinfo, JWKS, introspect):
login/callback/session/claim mapping, access-token-claims gap-fill
(minimal ID token + sub-only userinfo), CSRF 403→pass, refresh +
rotation, RP logout URL, back-channel logout by sid (+ invalid token
400), opaque introspection active/inactive, preset defaults,
BffSessionService API, plain-secret rejection.
`OidcIdentityHttpTest`: Bearer JWT suite + authority-prefix/roles
mapping.

### Partials / not done

- Sessions + pending login state are in-memory: lost on restart, not
  shared across replicas (storage-agnostic API, JDBC/Redis later).
- No real IdP test yet (Keycloak/WSO2 container, Entra/Okta tenant);
  Entra groups overage not resolved (Graph directory P1).
  2026-12-17 Asgardeo (WSO2) real-IdP test, after Bot Detection was
  disabled in the console: user login, authorization-code callback,
  BFF session, `/api/identity/me` (authenticated, tenant `default`
  via default-tenant) and forced server-side refresh all PASS.
  First run: claims released were only `sub`, `sid`, `org_id`,
  `org_handle` (`toan`), `org_name` — no groups/email, Design 403
  `MODELING_FORBIDDEN`, and IdP logout failed on the unregistered
  post-logout URI (evidence `142`/`143`).
  Re-test after Olivia enabled user attributes, created group
  `admin` + an application role, assigned the user, and registered
  the post-logout URI: the attributes landed **only in the access
  token** (`email`, `username`, `groups=[admin]`,
  `roles=[test, everyone]`; `application_roles` and `name` absent
  everywhere; ID token still sub/org only, userinfo sub only).
  BFF now merges access-token JWT claims as gap-fill (above), so
  `/api/identity/me` returns groups `[admin, everyone, test]` +
  email, Design workspaces and modeling definitions return 200
  (evidence `144-asgardeo-claims-login.png`, 0 pageerror), forced
  server-side refresh PASS (30 refreshes under a 7200 s skew, no
  failure), manual refresh grant 200, and IdP logout PASS:
  post-logout redirect accepted, reopening the frontend lands on
  the Asgardeo Sign In form with no silent re-login (evidence
  `145`/`146`). Tenant claim for Asgardeo is `org_handle`/`org_id`,
  not `a_org`; tenant `default` still comes from the
  default-tenant fallback. Sandbox note: Java outbound TCP is
  blocked (even to a localhost proxy), so the backend IdP calls ran
  through a temporary curl transport that was reverted after the
  test (source diff verified clean, jar rebuilt); the JDK transport
  itself still needs a run on a machine with direct egress.
- Refresh keeps login-time groups/tenant; only tokens/subject update.
- No front-channel logout, no token revocation call on logout, no
  audit log of login/logout/denied beyond INFO logs.
- `GET /logout` is CSRF-able by design (direct link); frontend uses
  the CSRF-protected POST.

## P2/P3 tích hợp (2026-12-17)

- Directory: Entra Graph + WSO2 SCIM2 query + LDAP/AD (JNDI) adapters,
  cache TTL, sync vào Org UserProfile (externalId/source/department/
  jobTitle/active/lastSyncAt, tombstone khi biến mất). Chi tiết:
  `identity-directory-status.md`.
- SCIM 2.0 server `/scim/v2/**` (Users/Groups CRUD/PATCH/filter/paging/
  discovery), provisioner bearer `secret://`, tắt mặc định; security
  chain permit path này vì bearer SCIM là cổng auth.
- Opaque token introspection (WSO2 opaque) trong P1 ở trên.
- SAML 2.0 SP `/api/identity/saml/**`: metadata, AuthnRequest redirect,
  ACS signature/conditions/audience/recipient/replay validation, attribute
  mapping, SLO; session qua BFF chung. Tắt mặc định. Chi tiết:
  `identity-saml-status.md`.
- Đã test IdP thật WSO2 Asgardeo + AWS Cognito (chi tiết ở P1
  Partials); Entra/Okta/Keycloak/ADFS/LDAP vẫn fake IdP/seam tests
  only, cần tenant/container thật của Olivia/CI để chứng minh.

## Admin UI cấu hình Identity/IdP (2026-12-17)

- Design → **Identity** (admin / `access-identity-admin`): preset
  generic/entra/keycloak/okta/wso2/cognito, mode, issuer/discovery,
  endpoint overrides, client ID, **secret chỉ `secret://` ref**
  (plain secret bị 422, không lưu/trả plaintext), redirect/logout,
  scopes, claim mapping, default tenant, audience, opaque
  introspection.
- Backend `identity/admin`: config draft/active/previous lưu DB
  theo tenant, env fallback khi chưa có DB config, audit
  SAVE_DRAFT/TEST/ACTIVATE/ACTIVATE_REJECTED/ROLLBACK(_ENV).
  API `/api/identity/admin/provider` GET/PUT, `/test`, `/activate`,
  `/rollback`, `/audit`.
- Anti-lockout: activate chạy validate + test discovery/JWKS/
  endpoints/issuer/secret-ref resolvability trước; fail thì 422
  `IDENTITY_CONFIG_TEST_FAILED`, active cũ giữ nguyên. Rollback về
  previous active (test lại trước) hoặc env fallback.
- Reload runtime không restart: `IdentityProperties` + discovery/
  JWKS cache clear, JWT decoder rebuild theo issuer/JWKS/audience
  fingerprint, `RuntimeIdentityGuardFilter` chặn API chưa auth khi
  chuyển dev-header → oidc lúc runtime. Startup nạp active DB của
  tenant default.
- Partial: một active provider lái login cho node (tenant activate
  cuối); chưa có per-tenant login routing. Bearer JWT khi chain
  khởi động ở dev-header rồi switch oidc runtime: session login
  hoạt động + guard chặn unauth, Bearer resource-server đầy đủ cần
  restart ở oidc mode. Secret vẫn phải provision ngoài UI
  (env/Vault qua `secret://`).
- Evidence `152-identity-admin.png`.
