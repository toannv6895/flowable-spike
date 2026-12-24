package com.example.spike.identity.admin;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.identity.application.IdentityProperties;
import com.example.spike.identity.application.OidcClientService;
import com.example.spike.identity.domain.ErrorCodes;
import com.example.spike.identity.api.IdentityDefaults;
import com.example.spike.identity.domain.IdentityException;
import com.example.spike.audit.api.AuditDefaults;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;
import com.example.spike.audit.api.AuditTrail;

/**
 * Admin Identity/IdP configuration: DB draft/active per tenant,
 * env fallback, validate + live test before activation, runtime
 * reload without restart, previous-active rollback and audit.
 * Client secret is only ever a {@code secret://} reference.
 *
 * <p>Runtime: per-tenant providers live in {@link TenantProviderRegistry}
 * (login discovery by email domain/org handle/tenant, Bearer by issuer,
 * refresh by session tenant). The global properties still mirror the
 * default tenant's active config for env-fallback paths.
 */
@Service
public class IdentityAdminService {
    private static final Logger LOG =
            LoggerFactory.getLogger(IdentityAdminService.class);
    public static final String PERMISSION = "access-identity-admin";
    private static final Set<String> PRESETS = Set.of(
            IdentityProperties.PRESET_GENERIC,
            IdentityProperties.PRESET_ENTRA,
            IdentityProperties.PRESET_KEYCLOAK,
            IdentityProperties.PRESET_OKTA,
            IdentityProperties.PRESET_WSO2,
            IdentityProperties.PRESET_COGNITO);

    private final IdentityProperties properties;
    private final org.springframework.core.env.Environment environment;
    private final OidcClientService oidcClient;
    private final IdentityProviderConfigRepository configs;
    private final IdentityAdminAuditRepository audits;
    private final AuditTrail unifiedAudit;
    private final TenantProviderRegistry registry;
    private final ObjectMapper mapper = new ObjectMapper();
    private final IdentityProviderSettings envSettings;
    private final IdentityProperties.Oidc envOidcBase;
    private volatile String activeTenant;
    private volatile String activeSource = "env";
    private com.example.spike.identity.application.IdentityClaimMapper claimMapper;
    private com.example.spike.identity.access.AppAccessService access;
    private com.example.spike.identity.directory.DirectoryProperties
            directoryProperties;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setDirectoryProperties(com.example.spike.identity.directory
            .DirectoryProperties directoryProperties) {
        this.directoryProperties = directoryProperties;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setBatch4(com.example.spike.identity.application
                    .IdentityClaimMapper claimMapper,
            org.springframework.beans.factory.ObjectProvider<
                    com.example.spike.identity.access.AppAccessService> access) {
        this.claimMapper = claimMapper;
        this.access = access == null ? null : access.getIfAvailable();
    }

    public IdentityAdminService(IdentityProperties properties,
            org.springframework.core.env.Environment environment,
            OidcClientService oidcClient,
            IdentityProviderConfigRepository configs,
            IdentityAdminAuditRepository audits,
            AuditTrail unifiedAudit,
            TenantProviderRegistry registry) {
        this.properties = properties;
        this.environment = environment;
        this.oidcClient = oidcClient;
        this.configs = configs;
        this.audits = audits;
        this.unifiedAudit = unifiedAudit;
        this.registry = registry;
        this.envSettings = IdentityProviderSettings.from(properties);
        this.envOidcBase = envSettings.toOidc(properties.getOidc());
    }

    @PostConstruct
    void loadActiveOnStartup() {
        registry.reload();
        try {
            configs.findByTenantId(IdentityDefaults.DEFAULT_TENANT)
                    .filter(e -> e.getActiveJson() != null)
                    .ifPresent(e -> {
                        IdentityProviderSettings settings =
                                read(e.getActiveJson());
                        // P0 fail-closed (DL-P0-01): a stored DB config
                        // must not lower the mode to dev-header outside
                        // the dev profile, nor apply an unknown mode in
                        // any profile. Rejected + audited; the env
                        // config keeps running.
                        String rejection = modeRejection(settings);
                        if (rejection != null) {
                            LOG.warn("Identity DB config rejected at "
                                    + "startup tenant={}: {}",
                                    e.getTenantId(), rejection);
                            audit(e.getTenantId(),
                                    "ACTIVATE_REJECTED", null,
                                    "startup DB config rejected: "
                                            + rejection);
                            return;
                        }
                        apply(IdentityDefaults.DEFAULT_TENANT, settings);
                        activeTenant = e.getTenantId();
                        activeSource = "db";
                        LOG.info("Identity provider loaded from DB "
                                + "tenant={} preset={}", activeTenant,
                                properties.getOidc().getPreset());
                    });
        } catch (RuntimeException e) {
            LOG.warn("Identity DB config not loaded, env fallback: {}",
                    e.getMessage());
        }
    }

    /**
     * Why a settings mode may not be applied in the active profiles,
     * or {@code null} when it may. A null mode reads as dev-header
     * (the historical {@link #apply} default), so it is rejected
     * outside dev exactly like an explicit dev-header.
     */
    private String modeRejection(IdentityProviderSettings settings) {
        String mode = settings == null || settings.mode() == null
                ? IdentityProperties.MODE_DEV_HEADER
                : settings.mode().trim().toLowerCase();
        if (!IdentityProperties.MODE_OIDC.equals(mode)
                && !IdentityProperties.MODE_DEV_HEADER.equals(mode)) {
            return "mode must be oidc or dev-header";
        }
        if (IdentityProperties.MODE_DEV_HEADER.equals(mode)
                && !IdentityProperties.isDevProfile(environment)) {
            return "mode dev-header is only allowed in the dev profile";
        }
        return null;
    }

    public void requireAdmin(Set<String> groups) {
        // P0 fail-closed (DL-P0-03): empty/absent groups are never
        // admin or system on the HTTP path, in any mode or profile.
        // The error for a declared-but-unprivileged caller is
        // unchanged; an empty caller now receives the same error.
        if (groups != null && (groups.contains("admin")
                || groups.contains(PERMISSION))) {
            return;
        }
        throw forbidden();
    }

    private IdentityException forbidden() {
        return new IdentityException(ErrorCodes.FORBIDDEN, 403,
                "admin or " + PERMISSION + " group required");
    }

    @Transactional(readOnly = true)
    public Map<String, Object> view(String tenant) {
        String t = tenant(tenant);
        var entity = configs.findByTenantId(t).orElse(null);
        IdentityProviderSettings draft = entity != null
                && entity.getDraftJson() != null
                ? read(entity.getDraftJson()) : envSettings;
        IdentityProviderSettings active = entity != null
                && entity.getActiveJson() != null
                ? read(entity.getActiveJson()) : null;
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("tenantId", t);
        body.put("draft", draft);
        body.put("active", active);
        body.put("env", envSettings);
        body.put("source", entity != null && active != null
                ? "db" : "env");
        body.put("runtimeSource", activeSource);
        body.put("runtimeTenant", activeTenant);
        body.put("status", entity == null ? "ENV" : entity.getStatus());
        body.put("version", entity == null ? 0 : entity.getVersion());
        body.put("updatedBy", entity == null ? null
                : entity.getUpdatedBy());
        body.put("updatedAt", entity == null ? null
                : entity.getUpdatedAt().toString());
        body.put("hasPrevious", entity != null
                && entity.getPreviousActiveJson() != null);
        body.put("lastTest", entity == null
                || entity.getLastTestJson() == null ? null
                : readMap(entity.getLastTestJson()));
        body.put("presets", PRESETS.stream().sorted().toList());
        body.put("tenants", registry.all().stream().map(p -> Map.of(
                "tenantId", p.tenantId(), "source", p.source(),
                "preset", String.valueOf(p.settings().preset()),
                "issuer", p.issuer() == null ? "" : p.issuer())).toList());
        return body;
    }

    @Transactional
    public Map<String, Object> saveDraft(String tenant, String actor,
            IdentityProviderSettings settings) {
        validate(tenant, settings);
        var entity = entity(tenant);
        entity.setDraftJson(write(settings));
        entity.setStatus(entity.getActiveJson() == null
                ? "DRAFT" : "ACTIVE_DRAFT");
        entity.setVersion(entity.getVersion() + 1);
        entity.setUpdatedBy(actor);
        entity.touch();
        configs.save(entity);
        audit(tenant, "SAVE_DRAFT", actor,
                "preset=" + settings.preset() + " mode="
                        + settings.mode());
        return view(tenant);
    }

    @Transactional
    public Map<String, Object> test(String tenant, String actor,
            IdentityProviderSettings settings) {
        List<String> errors = validationErrors(tenant, settings);
        Map<String, Object> result = new LinkedHashMap<>();
        if (!errors.isEmpty()) {
            result.put("ok", false);
            result.put("checks", errors.stream().map(e -> Map.of(
                    "name", "validation", "ok", false,
                    "detail", e)).toList());
        } else if (!IdentityProperties.MODE_OIDC
                .equalsIgnoreCase(settings.mode())) {
            result.put("ok", true);
            result.put("checks", List.of(Map.of("name", "mode",
                    "ok", true, "detail", "dev-header")));
        } else {
            var test = oidcClient.testConfiguration(tenant,
                    settings.toOidc(envOidcBase));
            result.put("ok", test.ok());
            result.put("checks", test.checks());
            result.put("endpoints", test.endpoints());
        }
        var entity = entity(tenant);
        entity.setLastTestJson(writeMap(result));
        entity.touch();
        configs.save(entity);
        audit(tenant, "TEST", actor, "ok=" + result.get("ok")
                + " preset=" + settings.preset());
        return result;
    }

    @Transactional
    public Map<String, Object> activate(String tenant, String actor,
            IdentityProviderSettings settings) {
        // Anti-lockout: validate + live test first; on failure the
        // currently active config keeps running untouched.
        Map<String, Object> result = test(tenant, actor, settings);
        if (!Boolean.TRUE.equals(result.get("ok"))) {
            audit(tenant, "ACTIVATE_REJECTED", actor,
                    "test failed preset=" + settings.preset());
            throw new IdentityException("IDENTITY_CONFIG_TEST_FAILED",
                    422, "Identity provider test failed; active "
                    + "configuration unchanged: " + result.get("checks"));
        }
        var entity = entity(tenant);
        entity.setPreviousActiveJson(entity.getActiveJson());
        entity.setActiveJson(write(settings));
        entity.setDraftJson(write(settings));
        entity.setStatus("ACTIVE");
        entity.setVersion(entity.getVersion() + 1);
        entity.setUpdatedBy(actor);
        entity.touch();
        configs.save(entity);
        apply(tenant(tenant), settings);
        registry.reload();
        activeTenant = tenant(tenant);
        activeSource = "db";
        audit(tenant, "ACTIVATE", actor, "preset=" + settings.preset()
                + " mode=" + settings.mode() + " issuer="
                + settings.issuerUri());
        Map<String, Object> body = view(tenant);
        body.put("test", result);
        return body;
    }

    @Transactional
    public Map<String, Object> rollback(String tenant, String actor) {
        var entity = configs.findByTenantId(tenant(tenant))
                .orElseThrow(() -> new IdentityException(
                        "IDENTITY_CONFIG_NOT_FOUND", 404,
                        "No identity config for tenant"));
        if (entity.getPreviousActiveJson() == null) {
            // Roll back to env fallback — through the same mode check
            // as activate (env dev-header outside dev already fails
            // startup; this keeps the runtime path closed regardless).
            String rejection = modeRejection(envSettings);
            if (rejection != null) {
                audit(tenant, "ROLLBACK_REJECTED", actor,
                        "env rollback rejected: " + rejection);
                throw new IdentityException(
                        "IDENTITY_CONFIG_TEST_FAILED", 422,
                        "Rollback target rejected; active "
                                + "configuration unchanged: "
                                + rejection);
            }
            entity.setActiveJson(null);
            entity.setStatus("ENV");
            entity.setVersion(entity.getVersion() + 1);
            entity.setUpdatedBy(actor);
            entity.touch();
            configs.save(entity);
            apply(tenant(tenant), envSettings);
            registry.reload();
            activeTenant = null;
            activeSource = "env";
            audit(tenant, "ROLLBACK_ENV", actor, "env fallback");
            return view(tenant);
        }
        IdentityProviderSettings previous =
                read(entity.getPreviousActiveJson());
        Map<String, Object> result = test(tenant, actor, previous);
        if (!Boolean.TRUE.equals(result.get("ok"))) {
            // Includes a previous-active dev-header config outside
            // the dev profile (validation error in test()).
            audit(tenant, "ROLLBACK_REJECTED", actor,
                    "rollback target test failed preset="
                            + previous.preset() + " mode="
                            + previous.mode());
            throw new IdentityException("IDENTITY_CONFIG_TEST_FAILED",
                    422, "Rollback target test failed; active "
                    + "configuration unchanged");
        }
        String current = entity.getActiveJson();
        entity.setActiveJson(entity.getPreviousActiveJson());
        entity.setPreviousActiveJson(current);
        entity.setDraftJson(entity.getActiveJson());
        entity.setStatus("ACTIVE");
        entity.setVersion(entity.getVersion() + 1);
        entity.setUpdatedBy(actor);
        entity.touch();
        configs.save(entity);
        apply(tenant(tenant), previous);
        registry.reload();
        activeTenant = tenant(tenant);
        activeSource = "db";
        audit(tenant, "ROLLBACK", actor,
                "preset=" + previous.preset());
        return view(tenant);
    }

    /**
     * STEPUP residual R2: a controller-gate rejection of activate
     * (MFA step-up) never reaches {@link #activate}, so without this
     * the identity trail had no trace of the rejection while a
     * blocked deploy audits FAILURE once (R3). Records exactly one
     * ACTIVATE_REJECTED row; {@link #audit} maps REJECTED to the
     * unified FAILURE outcome, never a duplicate SUCCESS.
     */
    public void auditActivateRejected(String tenant, String actor,
            String reason) {
        audit(tenant, "ACTIVATE_REJECTED", actor,
                "rejected: " + reason);
    }

    /**
     * STEPUP R1: same exactly-one FAILURE audit for a step-up
     * rejection of identity-config rollback (action
     * identity-rollback) and of a deprovision-policy change, so no
     * gated endpoint rejects without a trail row.
     */
    public void auditRollbackRejected(String tenant, String actor,
            String reason) {
        audit(tenant, "ROLLBACK_REJECTED", actor,
                "rejected: " + reason);
    }

    public void auditDeprovisionPolicyRejected(String tenant,
            String actor, String reason) {
        audit(tenant, "DEPROVISION_POLICY_REJECTED", actor,
                "rejected: " + reason);
    }

    /**
     * STEPUP self-toggle residual: same exactly-one FAILURE audit
     * for a step-up rejection of a PUT that would weaken the
     * enabled step-up policy itself.
     */
    public void auditStepUpPolicyRejected(String tenant,
            String actor, String reason) {
        audit(tenant, "STEP_UP_POLICY_REJECTED", actor,
                "rejected: " + reason);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> auditTrail(String tenant) {
        return audits.findTop50ByTenantIdOrderByCreatedAtDesc(
                tenant(tenant)).stream().map(a -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", a.getId());
            m.put("action", a.getAction());
            m.put("actor", a.getActor());
            m.put("detail", a.getDetail());
            m.put("createdAt", a.getCreatedAt().toString());
            return m;
        }).toList();
    }

    /**
     * Global properties mirror only the default tenant (env-fallback
     * paths); other tenants route through the registry, so activating
     * tenant A never changes tenant B's login/Bearer behaviour.
     */
    private void apply(String tenant, IdentityProviderSettings settings) {
        // Last line of defence: callers validate/audit first, but no
        // path may apply dev-header outside dev or an unknown mode.
        String rejection = modeRejection(settings);
        if (rejection != null) {
            throw new IllegalStateException(
                    "Identity config not applied: " + rejection);
        }
        if (IdentityDefaults.DEFAULT_TENANT.equals(tenant)) {
            properties.setMode(settings.mode() == null
                    ? IdentityProperties.MODE_DEV_HEADER
                    : settings.mode().trim());
            properties.setOidc(settings.toOidc(envOidcBase));
        }
        oidcClient.clearCache();
    }

    public List<String> validationErrors(String tenant,
            IdentityProviderSettings s) {
        List<String> errors = validationErrors(s);
        if (s == null) {
            return errors;
        }
        String type = s.directoryType() == null ? ""
                : s.directoryType().trim().toLowerCase();
        boolean external = !type.isBlank()
                && !"local".equals(type) && !"scim".equals(type);
        if (external) {
            String t = tenant(tenant);
            boolean globalServes = directoryProperties != null
                    && t.equals(com.example.spike.identity.directory
                            .LocalConfigDirectoryProvider.effective(
                                    directoryProperties.getTenantId()))
                    && type.equals(directoryProperties.normalizedType());
            if (!globalServes && !com.example.spike.identity.directory
                    .TenantDirectoryResolver.hasTenantConfig(type, s)) {
                errors.add("directoryType '" + type + "' for tenant "
                        + t + " needs its own directory connection"
                        + " config (directoryBaseUrl/directoryRealm/"
                        + "directoryClientId/directoryClientSecretRef"
                        + " or the type's equivalent); the global"
                        + " directory is never shared across tenants");
            }
        }
        return errors;
    }

    public List<String> validationErrors(
            IdentityProviderSettings s) {
        List<String> errors = new ArrayList<>();
        if (s == null) {
            return List.of("settings required");
        }
        String mode = s.mode() == null ? "" : s.mode().trim();
        if (!IdentityProperties.MODE_OIDC.equalsIgnoreCase(mode)
                && !IdentityProperties.MODE_DEV_HEADER
                        .equalsIgnoreCase(mode)) {
            errors.add("mode must be oidc or dev-header");
        }
        // P0 fail-closed: draft/test/activate of dev-header outside
        // the dev profile is a validation error (activate then audits
        // ACTIVATE_REJECTED and keeps the active config, as for any
        // failed test).
        String rejection = mode.isEmpty() ? null : modeRejection(s);
        if (rejection != null && !errors.contains(rejection)) {
            errors.add(rejection);
        }
        String preset = s.preset() == null ? ""
                : s.preset().trim().toLowerCase();
        if (!PRESETS.contains(preset)) {
            errors.add("preset must be one of " + PRESETS);
        }
        if (s.clientSecretRef() != null
                && !s.clientSecretRef().isBlank()
                && com.example.spike.secrets.api.SecretRefs
                        .tenantName(s.clientSecretRef().trim()) == null) {
            errors.add("clientSecretRef must be secret://<name> "
                    + "(no env/store path; operator binding decides "
                    + "the backend)");
        }
        url(errors, "issuerUri", s.issuerUri());
        url(errors, "discoveryUri", s.discoveryUri());
        url(errors, "jwkSetUri", s.jwkSetUri());
        url(errors, "authorizationUri", s.authorizationUri());
        url(errors, "tokenUri", s.tokenUri());
        url(errors, "userInfoUri", s.userInfoUri());
        url(errors, "endSessionUri", s.endSessionUri());
        url(errors, "introspectionUri", s.introspectionUri());
        url(errors, "redirectUri", s.redirectUri());
        url(errors, "postLogoutRedirectUri",
                s.postLogoutRedirectUri());
        if (IdentityProperties.MODE_OIDC.equalsIgnoreCase(mode)) {
            if (blank(s.clientId())) {
                errors.add("clientId required in oidc mode");
            }
            if (blank(s.redirectUri())) {
                errors.add("redirectUri required in oidc mode");
            }
            if (blank(s.issuerUri()) && blank(s.discoveryUri())
                    && (blank(s.authorizationUri())
                            || blank(s.tokenUri())
                            || blank(s.jwkSetUri()))) {
                errors.add("issuerUri/discoveryUri or endpoint "
                        + "overrides required");
            }
            if (!blank(s.scopes()) && !List.of(s.scopes()
                    .split("[\\s,]+")).contains("openid")) {
                errors.add("scopes must include openid");
            }
        }
        if (!blank(s.directoryType()) && !List.of("local", "microsoft-graph",
                "wso2-scim", "ldap", "scim", "keycloak", "okta", "cognito")
                .contains(s.directoryType().trim().toLowerCase())) {
            errors.add("directoryType must be a known directory source");
        }
        for (String[] ref : new String[][]{
                {"directoryClientSecretRef", s.directoryClientSecretRef()},
                {"directoryPasswordRef", s.directoryPasswordRef()},
                {"directoryApiTokenRef", s.directoryApiTokenRef()},
                {"directoryAccessKeyRef", s.directoryAccessKeyRef()},
                {"directorySecretKeyRef", s.directorySecretKeyRef()}}) {
            if (!blank(ref[1]) && com.example.spike.secrets.api.SecretRefs
                    .tenantName(ref[1].trim()) == null) {
                errors.add(ref[0] + " must be secret://<name>");
            }
        }
        url(errors, "directoryBaseUrl", s.directoryBaseUrl());
        url(errors, "directoryTokenUrl", s.directoryTokenUrl());
        if (!blank(s.directoryRealm()) && !s.directoryRealm().trim()
                .matches("[A-Za-z0-9][A-Za-z0-9._-]*")) {
            errors.add("directoryRealm must be a slug");
        }
        if (!blank(s.emailDomains())) {
            for (String domain : s.emailDomains().split("[,\\s]+")) {
                String d = domain.trim().replaceFirst("^@", "");
                if (!d.matches("[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")) {
                    errors.add("emailDomains contains invalid domain: " + domain);
                }
            }
        }
        if (!blank(s.orgHandle()) && !s.orgHandle().trim()
                .matches("[A-Za-z0-9][A-Za-z0-9._-]*")) {
            errors.add("orgHandle must be a slug");
        }
        return errors;
    }

    private void validate(String tenant, IdentityProviderSettings s) {
        List<String> errors = validationErrors(tenant, s);
        if (!errors.isEmpty()) {
            throw new IdentityException("IDENTITY_CONFIG_INVALID",
                    422, String.join("; ", errors));
        }
    }

    private void url(List<String> errors, String name, String value) {
        if (blank(value)) {
            return;
        }
        try {
            URI uri = URI.create(value.trim());
            if (!"https".equalsIgnoreCase(uri.getScheme())
                    && !"http".equalsIgnoreCase(uri.getScheme())) {
                errors.add(name + " must be http(s) URL");
            }
            if (uri.getHost() == null) {
                errors.add(name + " must be absolute URL");
            }
        } catch (IllegalArgumentException e) {
            errors.add(name + " is not a valid URL");
        }
    }

    private IdentityProviderConfigEntity entity(String tenant) {
        return configs.findByTenantId(tenant(tenant)).orElseGet(() -> {
            var e = new IdentityProviderConfigEntity();
            e.setTenantId(tenant(tenant));
            return e;
        });
    }

    private void audit(String tenant, String action, String actor,
            String detail) {
        var a = new IdentityAdminAuditEntity();
        a.setTenantId(tenant(tenant));
        a.setAction(action);
        a.setActor(actor == null || actor.isBlank() ? "system" : actor);
        a.setDetail(detail);
        audits.save(a);
        String category = action.contains("STEP_UP")
                ? AuditDefaults.SESSION
                : action.contains("POLICY") ? AuditDefaults.ABAC
                        : AuditDefaults.CONFIG;
        unifiedAudit.record(AuditTrail.AuditEvent.user(tenant(tenant),
                category, "identity." + action.toLowerCase(), actor,
                "identityProvider", tenant(tenant),
                action.contains("REJECTED") ? AuditDefaults.FAILURE
                        : AuditDefaults.SUCCESS, detail)
                .withContext(AuditTrail.Context.of("identity",
                        "identity/admin").withSensitive(true)));
    }

    private String tenant(String tenant) {
        return tenant == null || tenant.isBlank()
                ? IdentityDefaults.DEFAULT_TENANT : tenant.trim();
    }

    private boolean blank(String v) {
        return v == null || v.isBlank();
    }

    private String write(IdentityProviderSettings s) {
        try {
            return mapper.writeValueAsString(s);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private String writeMap(Map<String, Object> m) {
        try {
            return mapper.writeValueAsString(m);
        } catch (Exception e) {
            return "{}";
        }
    }

    private IdentityProviderSettings read(String json) {
        try {
            return mapper.readValue(json,
                    IdentityProviderSettings.class);
        } catch (Exception e) {
            throw new IllegalStateException(
                    "Stored identity config unreadable", e);
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> readMap(String json) {
        try {
            return mapper.readValue(json, Map.class);
        } catch (Exception e) {
            return Map.of();
        }
    }

    /**
     * Dry-run login / claim preview (Batch4): maps sample claims
     * through the candidate settings without creating a session or
     * touching active config. Secrets are never echoed (settings
     * carry secret:// refs only).
     */
    public Map<String, Object> dryRun(String tenant,
            IdentityProviderSettings settings,
            Map<String, Object> sampleClaims) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("tenantId", tenant(tenant));
        out.put("validationErrors", validationErrors(tenant, settings));
        out.put("diff", diff(tenant, settings));
        if (claimMapper == null) {
            out.put("ok", false);
            out.put("error", "claim mapper unavailable");
            return out;
        }
        var oidc = settings.toOidc(envOidcBase);
        out.put("claimNames", claimMapper.claimNames(oidc));
        try {
            var mapped = claimMapper.map(
                    sampleClaims == null ? Map.of() : sampleClaims, oidc);
            Map<String, Object> identity = new LinkedHashMap<>();
            identity.put("user", mapped.user());
            identity.put("subject", mapped.subject());
            identity.put("tenant", mapped.tenant());
            identity.put("groups", mapped.groups());
            identity.put("roles", mapped.roles());
            identity.put("name", mapped.name());
            identity.put("email", mapped.email());
            identity.put("acr", mapped.acr());
            identity.put("amr", mapped.amr());
            identity.put("groupsOverage", mapped.groupsOverage());
            if (access != null) {
                java.util.Set<String> authorities =
                        new java.util.LinkedHashSet<>(mapped.groups());
                authorities.addAll(mapped.roles());
                identity.put("effectivePermissions",
                        access.effectivePermissions(mapped.tenant(),
                                authorities));
            }
            out.put("ok", true);
            out.put("identity", identity);
            List<String> warnings = new ArrayList<>();
            if (mapped.groups().isEmpty()) {
                warnings.add("No groups mapped: user would be unprivileged");
            }
            if (mapped.groupsOverage()) {
                warnings.add("Groups overage: directory lookup required");
            }
            if (!tenant(tenant).equals(mapped.tenant())) {
                warnings.add("Mapped tenant " + mapped.tenant()
                        + " != admin tenant " + tenant(tenant));
            }
            out.put("warnings", warnings);
        } catch (RuntimeException e) {
            out.put("ok", false);
            out.put("error", e.getMessage());
        }
        return out;
    }

    /** Field-level diff candidate vs active (or env) settings. */
    public List<Map<String, Object>> diff(String tenant,
            IdentityProviderSettings candidate) {
        var entity = configs.findByTenantId(tenant(tenant)).orElse(null);
        IdentityProviderSettings base = entity != null
                && entity.getActiveJson() != null
                ? read(entity.getActiveJson()) : envSettings;
        List<Map<String, Object>> changes = new ArrayList<>();
        for (var component : IdentityProviderSettings.class
                .getRecordComponents()) {
            try {
                Object before = component.getAccessor().invoke(base);
                Object after = component.getAccessor().invoke(candidate);
                if (!java.util.Objects.equals(
                        String.valueOf(before), String.valueOf(after))) {
                    Map<String, Object> change = new LinkedHashMap<>();
                    change.put("field", component.getName());
                    change.put("from", before);
                    change.put("to", after);
                    changes.add(change);
                }
            } catch (ReflectiveOperationException ignored) {
                // record accessor always works
            }
        }
        return changes;
    }
}
