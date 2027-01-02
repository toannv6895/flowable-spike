# Identity P3 — SAML 2.0 Service Provider

Status: implemented (backend), disabled by default, not yet tested against a
real IdP (fake-IdP test only). Parity label: **own implementation** — per
`identity-entra-research.md` (SAML sections), Flowable Enterprise markets
OAuth/SAML for Cloud but its technical docs centre on OIDC/OAuth2; SAML is
"feasible via customization, not proven as a standard product
configuration". This SP therefore maps assertions into the same principal
model as OIDC (user / tenant / groups) so authorization does not fork.
Target IdPs when a customer asks: ADFS, Okta, WSO2 IS (`/samlsso`), Entra,
Keycloak.

No OpenSAML/Spring-Security-SAML dependency: JDK XML DSig
(`javax.xml.crypto.dsig`) + hardened DOM parsing only.

## Endpoints — security permit required

All SAML endpoints must be **permit-all** in the security filter chain
(the browser arrives unauthenticated; the IdP posts the assertion). This
module does not edit the security configuration (Identity P1 ownership);
the pattern below is what it requires, and the P1 security work has
already added it to `IDENTITY_PUBLIC_PATHS` in
`IdentitySecurityConfiguration`:

```
/api/identity/saml/**
```

| Method | Path | Purpose |
|---|---|---|
| GET | `/api/identity/saml/metadata` | SP EntityDescriptor XML (`application/samlmetadata+xml`) for the IdP admin |
| GET | `/api/identity/saml/login?relayState=/path` | SP-initiated SSO: 302 to IdP, Redirect-binding AuthnRequest (raw DEFLATE + Base64, RelayState) |
| POST | `/api/identity/saml/acs` | Assertion Consumer Service: form `SAMLResponse` + `RelayState`; validates, creates BFF session, sets cookie, 302 to RelayState |
| GET | `/api/identity/saml/logout` | SP-initiated SLO: destroys local BFF session, 302 LogoutRequest to IdP SLO endpoint |
| GET/POST | `/api/identity/saml/slo` | IdP-initiated LogoutRequest (answers LogoutResponse) and LogoutResponse (finishes local logout) |

CSRF: the ACS/SLO POSTs come from the IdP and cannot carry the BFF CSRF
token; `BffSessionFilter` already exempts `/api/identity/saml/**`.

On a valid assertion the ACS calls
`BffSessionService.create(user, tenant, groups, name, email, sessionIndex, "saml")`
(`identity/application/BffSessionService`), sets the session cookie via
`sessionCookieHeader(...)` (cookie name/flags/TTL are owned by the BFF /
`IdentityProperties`, shared with OIDC), binds the NameID as session
subject when it differs from the mapped user id (so SLO matching works),
and redirects. The frontend reads the CSRF token from
`GET /api/identity/me` as with OIDC.

RelayState is attacker-controlled: only local absolute paths (`/…`, not
`//host`, no backslashes) are honoured; anything else falls back to
`post-login-url` / `post-logout-url`.

## Configuration (`spike.identity.saml.*`)

Own properties class `identity/saml/SamlProperties`; nothing was added to
`application.properties` (parallel-agent ownership) — set these in
properties/environment when enabling:

```properties
spike.identity.saml.enabled=true
spike.identity.saml.sp-entity-id=https://app.example.com/saml
spike.identity.saml.acs-url=https://app.example.com/api/identity/saml/acs
# spike.identity.saml.slo-url=...        # default: acs-url with /acs -> /slo
spike.identity.saml.idp-entity-id=https://idp.example.com
spike.identity.saml.idp-sso-url=https://idp.example.com/sso
spike.identity.saml.idp-slo-url=https://idp.example.com/slo
spike.identity.saml.idp-certificate=secret://saml-idp-cert
# rotation overlap, additional accepted IdP certs:
# spike.identity.saml.idp-certificates[0]=secret://saml-idp-cert-next
spike.identity.saml.sp-certificate=/etc/spike/saml/sp-cert.pem
spike.identity.saml.sp-private-key=secret://saml-sp-key
spike.identity.saml.sign-requests=true
spike.identity.saml.default-tenant=default
```

Certificates/keys are only ever `secret://name` references or file paths
(PEM or DER; private key unencrypted PKCS#8 RSA/EC) — plain PEM in
properties is treated as a (missing) file path and rejected at load.
`secret://name` resolves from `spike.identity.saml.secrets.<name>`
configuration or the `SAML_SECRET_<NAME>` environment variable (Vault/KMS
injection), same convention as the notification module. Resolved values
are never logged.

When `enabled=true`, missing required settings fail startup fast. When
disabled (default) every endpoint returns `503 SAML_DISABLED`.

Other knobs (defaults): `name-id-format` (emailAddress),
`authn-context-class-ref` (unset = omitted), `audience` (SP entity ID),
`require-audience=true`, `require-recipient=true`,
`allow-idp-initiated=true`, `require-known-in-response-to=false`,
`require-signed-logout-requests=false`, `clock-skew-seconds=120`,
`max-response-bytes=524288`, `post-login-url=/`, `post-logout-url=/`,
attribute mapping below.

## Assertion validation (ACS)

Rejected with a stable `errorCode` (401 unless noted):

- malformed/oversized XML, DOCTYPE/XXE (hardened parser), non-Success
  status, `Destination` ≠ ACS URL, Issuer (response and assertion) ≠
  configured IdP entity ID;
- encrypted assertions (`SAML_ENCRYPTED_ASSERTION_UNSUPPORTED`, 400 —
  disable assertion encryption at the IdP), zero/multiple assertions;
- **unsigned** assertion+response (`SAML_UNSIGNED_ASSERTION`): a valid
  enveloped signature on the Assertion or on the enclosing Response is
  required. Signature rules: direct child of the element it signs, single
  Reference to that element's ID (anti-wrapping), RSA/ECDSA-SHA256+ only
  (no SHA-1/HMAC), SHA-256+ digests, inclusive/exclusive c14n, enveloped
  transform only (no XPath/XSLT). The verification key is always the
  configured IdP certificate; a KeyInfo certificate in the message is
  cross-checked against the configured certs, never trusted — an
  assertion signed by any other key (wrong cert) or tampered after
  signing is rejected. Expired configured IdP certs are rejected;
  `idp-certificates[]` allows rotation overlap;
- expired / not-yet-valid `Conditions` (with clock skew), missing or
  non-matching `AudienceRestriction`, missing bearer
  `SubjectConfirmation`, `Recipient` ≠ ACS URL, expired
  `SubjectConfirmationData`, InResponseTo inconsistencies;
- replayed assertion IDs (consumed until NotOnOrAfter);
  `require-known-in-response-to=true` additionally requires InResponseTo
  to name an AuthnRequest this node issued (consumed once).

## Attribute mapping

NameID is the user id unless `user-attribute` names an attribute carrying
it. Groups/roles/tenant/email/name come from the AttributeStatement
(matching `Name` or `FriendlyName`); role values are merged into the BFF
group list and kept separately on `SamlIdentity`. Configurable name lists
(`groups-attributes`, `roles-attributes`, `tenant-attributes`,
`email-attributes`, `name-attributes`); defaults cover the common
Entra/ADFS claim URIs (`…/claims/groups`, `…/claims/role`,
`…/identity/claims/tenantid`, `…/claims/emailaddress`), Okta/Keycloak
(`groups`, `roles`, `email`, `name`) and WSO2 attribute profiles. Tenant
falls back to `default-tenant`; with neither, login is rejected
(`SAML_TENANT_MISSING`, 403) rather than guessing a tenant. Comma/semicolon
multi-values are split. `AuthnStatement/@SessionIndex` becomes the BFF
session `sid`.

## Single Logout (best effort)

- SP-initiated `GET /logout`: NameID/SessionIndex from the BFF session
  cookie (subject/sid) or explicit `nameId`/`sessionIndex` params;
  destroys the local session, clears the cookie, 302s a Redirect-binding
  LogoutRequest to `idp-slo-url` (query-signed when `sign-requests`).
  Without an IdP SLO URL or NameID it is a local logout only.
- IdP-initiated `GET/POST /slo` LogoutRequest: Redirect-binding query
  signature verified when present (raw encoded values), enveloped
  signature verified when present, Issuer checked; matching BFF sessions
  destroyed via `destroyBySidOrSubject(sessionIndex, nameId)`; answers a
  LogoutResponse (Redirect binding, or auto-submit POST form for the POST
  binding) echoing RelayState. Unsigned requests are accepted unless
  `require-signed-logout-requests=true` — they can only end the session
  they name, and the local cookie is always cleared.
- LogoutResponse at `/slo`: Issuer/signature checked as above, cookie
  cleared, redirect to RelayState/post-logout URL.

## Files

`src/main/java/com/example/spike/identity/saml/`:
`SamlController`, `SamlProperties`, `SamlConstants`, `SamlException`,
`SamlIdentity`, `SamlCredentialLoader`, `SamlXml`, `SamlXmlSignature`,
`SamlResponseValidator`, `SamlAttributeMapper`, `SamlRequestFactory`,
`SamlRedirectBinding`, `SamlMetadataService`, `SamlLogoutParser`,
`SamlReplayCache`.
Test: `src/test/java/com/example/spike/SamlIdentityTest.java` (fake IdP:
keytool-generated keypairs/certs, JDK-DSig-signed assertions).

## Partials / not done

- **Not tested against a real IdP** (ADFS/Okta/WSO2/Entra/Keycloak);
  only the fake-IdP test. Real-IdP quirks to verify there: signature
  placement (assertion vs response — both accepted), attribute names,
  NameID format, SLO behaviour.
- `application.properties` entries for `spike.identity.saml.*` are an
  integration step for the config owner (not touched here, parallel
  work); the security permit for `/api/identity/saml/**` was added by
  the P1 security work.
- Encrypted assertions / encrypted NameID: not supported (rejected with
  a clear code). SP metadata still publishes the cert for
  signing/encryption use.
- IdP metadata import (fetch/parse IdP EntityDescriptor, auto-rotation):
  not done; IdP endpoints/cert are configured manually, rotation is
  config-list overlap.
- Replay cache and issued-request store are in-memory/single-node (same
  partial as BFF sessions); multi-node needs a shared store.
- Artifact binding, ECP, NameID management/mapping, assertion query:
  not implemented (Redirect SSO + POST ACS + Redirect/POST SLO only).
- No frontend login button / IdP preset UI; `GET /login` is the entry
  point to link to.
- JIT directory provisioning from assertions: not done — the session
  carries mapped groups; directory sync stays with the directory/SCIM
  work, consistent with the research note that SSO does not replace the
  directory.
