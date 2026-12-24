package com.example.spike.identity.http;

import java.net.URI;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.identity.application.BffSessionService;
import com.example.spike.identity.application.IdentityClaimMapper;
import com.example.spike.identity.application.IdentityProperties;
import com.example.spike.identity.application.IdentityService;
import com.example.spike.identity.admin.TenantProviderRegistry;
import com.example.spike.identity.application.OidcClientService;
import com.example.spike.identity.api.IdentityDefaults;
import com.example.spike.identity.domain.ErrorCodes;
import com.example.spike.identity.sync.CanonicalMembershipService;
import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.identity.domain.IdentityException;
import com.example.spike.identity.infrastructure.security.JwtIdentityBridgeFilter;
import com.example.spike.kernel.http.ApiHeaders;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.web.api.HeaderAccessService;

/**
 * Identity API: directory picker (users/groups, tenant-scoped) plus
 * the BFF browser SSO surface — {@code GET /config} (public: mode,
 * preset, login/logout URLs), {@code GET /login} (302 to the IdP,
 * Authorization Code + PKCE), {@code GET /callback} (code exchange,
 * server-side session + HttpOnly cookie, 302 back), {@code GET /me}
 * (effective identity incl. CSRF token for session callers),
 * {@code POST|GET /logout} (destroy session, RP-initiated IdP
 * logout) and {@code POST /back-channel-logout} (IdP logout token
 * destroys sessions by sid/sub). In dev-header mode the directory/me
 * behaviour is unchanged and login endpoints report not-configured.
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class IdentityController {

    private static final Logger LOG =
            LoggerFactory.getLogger(IdentityController.class);

    private final IdentityService identityService;
    private final HeaderAccessService accessControl;
    private final IdentityProperties properties;
    private final BffSessionService sessions;
    private final OidcClientService oidcClient;
    private final IdentityClaimMapper claimMapper;
    private final CanonicalMembershipService membership;
    private final AuditTrail audit;
    private final TenantProviderRegistry registry;
    private final com.example.spike.identity.access.PickerService picker;
    private final com.example.spike.identity.access.AppAccessService access;
    private final org.springframework.beans.factory.ObjectProvider<
            com.example.spike.identity.saml.SamlProperties> samlProperties;
    private com.example.spike.identity.environment
            .EnvironmentRegistryService environmentRegistry;

    @org.springframework.beans.factory.annotation.Autowired(
            required = false)
    void setEnvironmentRegistry(
            com.example.spike.identity.environment
                    .EnvironmentRegistryService registryService) {
        this.environmentRegistry = registryService;
    }

    private java.util.Optional<com.example.spike.identity
            .environment.EnvironmentRegistryService.Snapshot>
            hostEnvironment(HttpServletRequest request) {
        if (environmentRegistry == null || request == null) {
            return java.util.Optional.empty();
        }
        return environmentRegistry.resolveHost(
                request.getHeader("Host"))
                .filter(env -> env.enabled());
    }

    public IdentityController(IdentityService identityService,
                              HeaderAccessService accessControl,
                              IdentityProperties properties,
                              BffSessionService sessions,
                              OidcClientService oidcClient,
                              IdentityClaimMapper claimMapper,
                              CanonicalMembershipService membership,
                              AuditTrail audit,
                              TenantProviderRegistry registry,
                              com.example.spike.identity.access.PickerService picker,
                              com.example.spike.identity.access.AppAccessService access,
                              org.springframework.beans.factory.ObjectProvider<
                                      com.example.spike.identity.saml.SamlProperties>
                                      samlProperties) {
        this.identityService = identityService;
        this.accessControl = accessControl;
        this.properties = properties;
        this.sessions = sessions;
        this.oidcClient = oidcClient;
        this.claimMapper = claimMapper;
        this.membership = membership;
        this.audit = audit;
        this.registry = registry;
        this.picker = picker;
        this.access = access;
        this.samlProperties = samlProperties;
    }

    /** Public bootstrap for the frontend: mode + where to log in/out. */
    @GetMapping(ApiPaths.CONFIG)
    public Map<String, Object> config() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("mode", properties.isOidcMode()
                ? IdentityProperties.MODE_OIDC
                : IdentityProperties.MODE_DEV_HEADER);
        body.put("preset", properties.getOidc().getPreset());
        body.put("bffLogin", properties.isBffLoginConfigured());
        body.put("loginUrl", properties.isBffLoginConfigured()
                ? ApiPaths.BASE + ApiPaths.LOGIN : null);
        body.put("logoutUrl", ApiPaths.BASE + ApiPaths.LOGOUT);
        body.put("csrfHeader", BffSessionService.CSRF_HEADER);
        body.put("tenantDiscovery", registry.hasMultipleProviders());
        var saml = samlProperties == null ? null
                : samlProperties.getIfAvailable();
        boolean samlEnabled = saml != null && saml.isEnabled();
        body.put("samlLogin", samlEnabled);
        body.put("samlLoginUrl", samlEnabled
                ? "/api/identity/saml/login" : null);
        body.put("frontChannelLogoutUrl",
                ApiPaths.BASE + "/front-channel-logout");
        return body;
    }

    /**
     * Caller's effective identity: {mode, authenticated, userId,
     * tenantId, groups, name, email, authMethod, csrfToken?}. Session
     * callers get their CSRF token here; Bearer callers get the mapped
     * claims; dev-header callers get the stand-in headers (null userId
     * = dev/system caller).
     */
    @GetMapping(ApiPaths.ME)
    public Map<String, Object> me(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            HttpServletRequest request) {
        var identity = accessControl.identity(user, tenant, groups);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("mode", properties.isOidcMode()
                ? IdentityProperties.MODE_OIDC
                : IdentityProperties.MODE_DEV_HEADER);
        body.put("authenticated", identity.userId() != null);
        body.put("userId", identity.userId());
        body.put("tenantId", identity.effectiveTenant());
        body.put("groups", identity.groups().stream()
                .filter(g -> !IdentityDefaults.NO_GROUPS_SENTINEL.equals(g))
                .sorted().toList());
        BffSessionService.Session session = session(request);
        if (session != null) {
            body.put("name", session.getName());
            body.put("email", session.getEmail());
            body.put("authMethod", session.getAuthMethod());
            body.put("csrfToken", session.getCsrfToken());
            body.put("acr", session.getAcr());
            body.put("amr", session.getAmr());
            body.put("authTime", session.getAuthTime() == null ? null
                    : session.getAuthTime().toString());
        } else if (request.getAttribute(
                JwtIdentityBridgeFilter.MAPPED_ATTRIBUTE)
                instanceof IdentityClaimMapper.MappedIdentity mapped) {
            body.put("name", mapped.name());
            body.put("email", mapped.email());
            body.put("authMethod", IdentityProperties.AUTH_METHOD_BEARER);
            body.put("roles", mapped.roles());
            body.put("allowedFeatures", mapped.allowedFeatures());
            body.put("userDefinitionKey", mapped.userDefinitionKey());
        } else {
            body.put("name", null);
            body.put("email", null);
            body.put("authMethod", properties.isOidcMode()
                    ? null : IdentityProperties.MODE_DEV_HEADER);
        }
        return body;
    }

    /**
     * Tenant discovery: hint = email (domain), org handle or tenant id.
     * Returns which tenant/provider would handle the login (no secrets).
     */
    @GetMapping("/discovery")
    public ResponseEntity<Map<String, Object>> discovery(
            @RequestParam(value = "hint", required = false) String hint,
            HttpServletRequest request) {
        var hostEnv = hostEnvironment(request);
        if (hostEnv.isPresent()) {
            // Host binds the tenant: discovery on an environment
            // host never points at another tenant's provider.
            var env = hostEnv.get();
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("found", true);
            body.put("tenantId", env.tenantId());
            body.put("environment", env.envKey());
            body.put("host", env.host());
            body.put("loginUrl", ApiPaths.BASE + ApiPaths.LOGIN);
            return ResponseEntity.ok(body);
        }
        var provider = registry.discover(hint);
        if (provider.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of(
                    "found", false, "errorCode", "IDENTITY_TENANT_NOT_FOUND"));
        }
        var p = provider.get();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("found", true);
        body.put("tenantId", p.tenantId());
        body.put("preset", p.settings().preset());
        body.put("mode", p.settings().mode());
        body.put("loginUrl", ApiPaths.BASE + ApiPaths.LOGIN
                + "?hint=" + java.net.URLEncoder.encode(
                        hint == null ? p.tenantId() : hint,
                        java.nio.charset.StandardCharsets.UTF_8));
        return ResponseEntity.ok(body);
    }

    /** Starts BFF login: 302 to the (tenant's) IdP authorization endpoint. */
    @GetMapping(ApiPaths.LOGIN)
    public ResponseEntity<Void> login(
            @RequestParam(value = "returnTo", required = false)
            String returnTo,
            @RequestParam(value = "hint", required = false) String hint,
            @RequestParam(value = "tenant", required = false) String tenant,
            @RequestParam(value = "login_hint", required = false)
            String loginHint,
            HttpServletRequest request) {
        String effectiveHint = hint != null && !hint.isBlank() ? hint : tenant;
        var provider = registry.discover(effectiveHint);
        OidcClientService.LoginStart start;
        var hostEnv = hostEnvironment(request);
        if (hostEnv.isPresent()) {
            var env = hostEnv.get();
            if (effectiveHint != null && !effectiveHint.isBlank()
                    && provider.isPresent()
                    && !env.tenantId().equals(
                            provider.get().tenantId())) {
                // Hint for another tenant on this host: fail
                // closed instead of logging into the wrong tenant.
                return ResponseEntity.status(HttpStatus.FOUND)
                        .location(URI.create("/?identity_error="
                                + "IDENTITY_ENV_TENANT_MISMATCH"))
                        .build();
            }
            var base = registry.forTenant(env.tenantId())
                    .map(p -> p.oidc())
                    .orElse(properties.getOidc());
            var envOidc = environmentRegistry.loginOidc(
                    env.tenantId(), env.envKey(), base);
            String forwardedHint = loginHint != null ? loginHint
                    : effectiveHint != null
                            && effectiveHint.contains("@")
                            ? effectiveHint : null;
            if (envOidc.isPresent()) {
                start = oidcClient.startLogin(returnTo,
                        env.tenantId(), envOidc.get(),
                        forwardedHint, null, env.envKey());
            } else {
                // Environment without its own login client uses
                // the tenant profile, still bound to this tenant.
                start = oidcClient.startLogin(returnTo,
                        env.tenantId(), base, forwardedHint);
            }
        } else if (provider.isPresent() && provider.get().isDb()) {
            var p = provider.get();
            String forwardedHint = loginHint != null ? loginHint
                    : effectiveHint != null && effectiveHint.contains("@")
                            ? effectiveHint : null;
            start = oidcClient.startLogin(returnTo, p.tenantId(), p.oidc(),
                    forwardedHint);
        } else if (effectiveHint != null && !effectiveHint.isBlank()
                && provider.isEmpty()) {
            return ResponseEntity.status(HttpStatus.FOUND)
                    .location(URI.create("/?identity_error="
                            + "IDENTITY_TENANT_NOT_FOUND"))
                    .build();
        } else {
            start = oidcClient.startLogin(returnTo);
        }
        return ResponseEntity.status(HttpStatus.FOUND)
                .location(URI.create(start.authorizationUrl())).build();
    }

    /**
     * IdP redirect target: exchanges the code, creates the BFF
     * session and redirects back into the app. Failures redirect to
     * {@code /?identity_error=<code>} instead of a raw error page.
     */
    @GetMapping(ApiPaths.CALLBACK)
    public ResponseEntity<Void> callback(
            @RequestParam(value = "code", required = false) String code,
            @RequestParam(value = "state", required = false) String state,
            @RequestParam(value = "error", required = false) String error,
            HttpServletRequest request) {
        try {
            if (error != null && !error.isBlank()) {
                throw new IdentityException(
                        OidcClientService.ERR_TOKEN, 401,
                        "IdP returned error: " + error);
            }
            OidcClientService.CompletedLogin login =
                    oidcClient.completeLogin(code, state,
                            hostEnvironment(request)
                                    .map(env -> env.envKey())
                                    .orElse(null));
            IdentityClaimMapper.MappedIdentity identity =
                    claimMapper.map(login.claims(), login.oidc());
            if (login.tenantId() != null && !login.tenantId().isBlank()
                    && !login.tenantId().equals(identity.tenant())) {
                // Token from tenant A's IdP must not land in tenant B.
                throw new IdentityException(ErrorCodes.TENANT_MISSING, 403,
                        "Token tenant does not match login tenant");
            }
            if (identity.groupsOverage()) {
                LOG.warn("Entra groups overage for {}: groups not in "
                        + "token, directory lookup required",
                        identity.user());
            }
            java.util.Set<String> loginGroups = new java.util.LinkedHashSet<>(
                    identity.groups());
            loginGroups.addAll(membership.authoritiesForUser(
                    identity.tenant(), identity.user()));
            BffSessionService.CreatedSession created = sessions.create(
                    identity.user(), identity.tenant(),
                    java.util.List.copyOf(loginGroups),
                    identity.name(), identity.email(), identity.sid(),
                    IdentityProperties.AUTH_METHOD_OIDC);
            sessions.attachAuthContext(created.sessionId(), identity.acr(),
                    identity.amr(), identity.authTime());
            sessions.attachTokens(created.sessionId(),
                    login.tokens().accessToken(),
                    login.tokens().refreshToken(),
                    login.tokens().idToken(),
                    login.tokens().accessTokenExpiresAt(Instant.now()),
                    identity.subject());
            LOG.info("OIDC BFF login: user={} tenant={} groups={}",
                    identity.user(), identity.tenant(),
                    identity.groups().size());
            audit.record(AuditTrail.AuditEvent.user(identity.tenant(),
                    AuditDefaults.LOGIN, "oidc.login", identity.user(),
                    "session", null, AuditDefaults.SUCCESS,
                    "groups=" + identity.groups().size())
                    .withContext(new AuditTrail.Context("identity",
                            "identity/login", created.sessionId(), null,
                            null, true)));
            return ResponseEntity.status(HttpStatus.FOUND)
                    .location(URI.create(login.returnTo()))
                    .header(HttpHeaders.SET_COOKIE,
                            sessions.sessionCookieHeader(created))
                    .build();
        } catch (IdentityException e) {
            LOG.warn("OIDC BFF callback failed: {} {}",
                    e.getErrorCode(), e.getMessage());
            audit.record(AuditTrail.AuditEvent.system(null,
                    AuditDefaults.DENIED, "oidc.login", "session", null,
                    AuditDefaults.DENY,
                    "errorCode=" + e.getErrorCode())
                    .withContext(AuditTrail.Context.of("identity",
                            "identity/login").withSensitive(true)));
            return ResponseEntity.status(HttpStatus.FOUND)
                    .location(URI.create("/?identity_error="
                            + e.getErrorCode()))
                    .build();
        }
    }

    /**
     * Logout for the frontend: destroys the local session and returns
     * the RP-initiated IdP logout URL to redirect to (null when the
     * IdP has no end-session endpoint). CSRF-protected like every
     * mutating session request.
     */
    @PostMapping(ApiPaths.LOGOUT)
    public ResponseEntity<Map<String, Object>> logout(
            HttpServletRequest request) {
        BffSessionService.Session before = session(request);
        boolean revoked = false;
        if (before != null && IdentityProperties.AUTH_METHOD_OIDC
                .equals(before.getAuthMethod())) {
            var oidc = registry.forTenant(before.getTenant())
                    .map(p -> p.oidc()).orElse(properties.getOidc());
            revoked = oidcClient.revokeToken(oidc,
                    before.getRefreshToken(), "refresh_token")
                    | oidcClient.revokeToken(oidc,
                            before.getAccessToken(), "access_token");
        }
        String logoutUrl = destroySession(request);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("logoutUrl", logoutUrl);
        body.put("tokenRevoked", revoked);
        // Front-channel: RP iframes the frontend loads to notify
        // other RPs/IdP of logout (OIDC Front-Channel Logout).
        body.put("frontChannelUrls", logoutUrl == null
                ? java.util.List.of() : java.util.List.of(logoutUrl));
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE,
                        sessions.clearCookieHeader())
                .body(body);
    }

    /**
     * GET logout is intentionally NOT a logout (CSRF: any third-party
     * page could log the user out with an img tag). Returns 405; the
     * frontend POSTs with the CSRF token.
     */
    @GetMapping(ApiPaths.LOGOUT)
    public ResponseEntity<Map<String, Object>> logoutRedirect() {
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED)
                .header(HttpHeaders.ALLOW, "POST")
                .body(Map.of("errorCode", "IDENTITY_LOGOUT_POST_ONLY",
                        "message", "Logout requires POST with CSRF token"));
    }

    /**
     * OIDC Front-Channel Logout: the IdP loads this URL in a hidden
     * iframe with iss + sid; matching BFF sessions are destroyed.
     * No cookie needed (third-party cookie may be blocked).
     */
    @GetMapping("/front-channel-logout")
    public ResponseEntity<String> frontChannelLogout(
            @RequestParam(value = "iss", required = false) String iss,
            @RequestParam(value = "sid", required = false) String sid) {
        int destroyed = sid == null || sid.isBlank() ? 0
                : sessions.destroyBySidOrSubject(sid, null);
        audit.record(AuditTrail.AuditEvent.system(null,
                AuditDefaults.LOGOUT, "oidc.front-channel-logout",
                "session", null, AuditDefaults.SUCCESS,
                "destroyed=" + destroyed));
        return ResponseEntity.ok()
                .contentType(MediaType.TEXT_HTML)
                .body("<!doctype html><title>logout</title>ok");
    }

    /**
     * MFA step-up: re-authenticate at the IdP with acr_values from
     * the tenant policy + prompt=login + max_age=0, returning to
     * returnTo. 302 to IdP; in dev mode reports not configured.
     */
    @GetMapping("/step-up")
    public ResponseEntity<Void> stepUp(
            @RequestParam(value = "action", required = false) String action,
            @RequestParam(value = "returnTo", required = false) String returnTo,
            @RequestParam(value = "tenant", required = false) String tenant,
            HttpServletRequest request) {
        BffSessionService.Session session = session(request);
        String t = tenant != null ? tenant
                : session != null ? session.getTenant() : "default";
        @SuppressWarnings("unchecked")
        java.util.List<String> acr = (java.util.List<String>)
                access.stepUpPolicy(t).getOrDefault("requiredAcr",
                        java.util.List.of());
        var provider = registry.forTenant(t);
        OidcClientService.LoginStart start = provider.isPresent()
                && provider.get().isDb()
                ? oidcClient.startLogin(returnTo, t, provider.get().oidc(),
                        session == null ? null : session.getEmail(), acr)
                : oidcClient.startLogin(returnTo, null,
                        properties.getOidc(),
                        session == null ? null : session.getEmail(), acr);
        return ResponseEntity.status(HttpStatus.FOUND)
                .location(URI.create(start.authorizationUrl())).build();
    }

    /**
     * Back-channel logout: the IdP POSTs a signed logout_token;
     * matching sessions (sid and/or sub) are destroyed server-side.
     */
    @PostMapping(value = ApiPaths.BACK_CHANNEL_LOGOUT,
            consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public ResponseEntity<Map<String, Object>> backChannelLogout(
            @RequestParam("logout_token") String logoutToken) {
        Map<String, Object> claims = null;
        IdentityException last = null;
        for (var provider : registry.all()) {
            try {
                claims = oidcClient.validateLogoutToken(provider.oidc(),
                        logoutToken);
                break;
            } catch (IdentityException e) {
                last = e;
            }
        }
        if (claims == null) {
            throw last != null ? last : new IdentityException(
                    OidcClientService.ERR_LOGOUT_TOKEN, 400,
                    "Invalid logout token");
        }
        String sid = IdentityClaimMapper.text(claims, "sid");
        String sub = IdentityClaimMapper.text(claims, "sub");
        int destroyed = sessions.destroyBySidOrSubject(sid, sub);
        LOG.info("OIDC back-channel logout: destroyed {} session(s)",
                destroyed);
        audit.record(AuditTrail.AuditEvent.system(null,
                AuditDefaults.LOGOUT, "oidc.back-channel-logout", "session",
                null, AuditDefaults.SUCCESS, "destroyed=" + destroyed));
        return ResponseEntity.ok(Map.of("destroyed", destroyed));
    }

    @GetMapping(ApiPaths.USERS)
    public Map<String, Object> users(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "0") int size,
            @RequestParam(required = false) String orgUnit,
            @RequestParam(required = false) String position,
            @RequestParam(required = false) String group,
            @RequestParam(required = false) Boolean activeOnly) {
        var identity = requireAccess(user, tenant, groups);
        var body = picker.users(identity.effectiveTenant(), q, page,
                size, orgUnit, position, group, activeOnly);
        boolean directoryAdmin = identity.groups().contains("admin")
                || identity.groups()
                        .contains("access-identity-admin");
        if (!directoryAdmin
                && body.get("items") instanceof java.util.List<?> items) {
            // Picker chọn người trong biểu mẫu chỉ cần id/tên/đơn
            // vị; email + group/role là dữ liệu quản trị danh bạ.
            for (Object item : items) {
                if (item instanceof Map<?, ?> map) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> mutable =
                            (Map<String, Object>) map;
                    mutable.remove("email");
                    mutable.remove("groups");
                    mutable.remove("roles");
                }
            }
        }
        return body;
    }

    @GetMapping(ApiPaths.GROUPS)
    public Map<String, Object> groups(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "0") int size,
            @RequestParam(required = false) String kind) {
        var identity = requireAccess(user, tenant, groups);
        return picker.groups(identity.effectiveTenant(), q, page, size, kind);
    }

    private String destroySession(HttpServletRequest request) {
        BffSessionService.Session session = session(request);
        if (session == null) {
            return null;
        }
        String idToken = session.getIdToken();
        sessions.destroy(session.getId());
        LOG.info("BFF logout: user={} authMethod={}", session.getUser(),
                session.getAuthMethod());
        audit.record(AuditTrail.AuditEvent.user(session.getTenant(),
                AuditDefaults.LOGOUT, "logout", session.getUser(),
                "session", null, AuditDefaults.SUCCESS,
                "authMethod=" + session.getAuthMethod())
                .withContext(new AuditTrail.Context("identity",
                        "identity/logout", session.getId(), null, null,
                        true)));
        if (!IdentityProperties.AUTH_METHOD_OIDC
                .equals(session.getAuthMethod())) {
            return null;
        }
        return registry.forTenant(session.getTenant())
                .map(p -> oidcClient.endSessionUrl(p.oidc(), idToken))
                .orElseGet(() -> oidcClient.endSessionUrl(idToken));
    }

    private BffSessionService.Session session(HttpServletRequest request) {
        Object attribute = request.getAttribute(
                JwtIdentityBridgeFilter.SESSION_ATTRIBUTE);
        if (attribute instanceof BffSessionService.Session session) {
            return session;
        }
        String sessionId = sessions.sessionIdFromCookieHeader(
                request.getHeader(HttpHeaders.COOKIE));
        return sessions.find(sessionId).orElse(null);
    }

    private HeaderAccessService.Identity requireAccess(String user,
                                                     String tenant,
                                                     String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        if (!accessControl.hasAccessForms(identity)) {
            throw new IdentityException(ErrorCodes.FORBIDDEN, 403,
                    "Permission "
                            + IdentityDefaults.PERMISSION_ACCESS_FORMS
                            + " is required");
        }
        return identity;
    }

    private static String firstNonBlank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }
}
