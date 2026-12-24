package com.example.spike.identity.environment;

import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.identity.application.IdentityProperties;
import com.example.spike.identity.domain.ErrorCodes;
import com.example.spike.identity.domain.IdentityException;
import com.example.spike.secrets.api.TenantSecrets;
import com.example.spike.web.api.EgressGuard;
import com.example.spike.web.api.HttpTransport;
import jakarta.annotation.PostConstruct;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Deployment-environment registry (dev/test/prod subdomain prefix +
 * per-environment OIDC). Host resolution is served from an
 * in-memory snapshot reloaded on every write, so the request path
 * never queries the database and a registry row takes effect
 * without restart. The client secret is write-only: it goes into
 * the tenant secret store and only a {@code secret://} reference
 * is kept on the row; no view ever returns the value or the
 * reference.
 */
@Service
public class EnvironmentRegistryService {

    private static final Logger LOG =
            LoggerFactory.getLogger(EnvironmentRegistryService.class);
    private static final Pattern ENV_KEY =
            Pattern.compile("[a-z][a-z0-9-]{0,31}");
    private static final Pattern DNS_LABEL =
            Pattern.compile("[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?");
    private static final Pattern GROUP_NAME =
            Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,127}");
    public static final String REQUEST_ATTRIBUTE =
            "spike.deploymentEnvironment";

    /** Immutable request-path view of one environment row. */
    public record Snapshot(String tenantId, String envKey,
            String displayName, String host, boolean production,
            boolean enabled, String oidcIssuer, String oidcAudience,
            Map<String, List<String>> roleMapping,
            List<String> accessGroups, List<String> adminGroups,
            String oidcClientId, String oidcRedirectUri,
            String oidcScopes, String oidcClientSecretRef,
            long version) {
        /** True when this environment carries its own login client. */
        public boolean hasLoginClient() {
            return enabled && oidcIssuer != null
                    && !oidcIssuer.isBlank()
                    && oidcClientId != null
                    && !oidcClientId.isBlank();
        }
    }

    private final DeploymentEnvironmentRepository repository;
    private final EnvironmentProperties properties;
    private final ObjectProvider<TenantSecrets> tenantSecrets;
    private final ObjectProvider<AuditTrail> audit;
    private final EgressGuard egressGuard;
    private final HttpTransport httpTransport;
    private final ObjectMapper mapper = new ObjectMapper();
    private volatile List<Snapshot> snapshots = List.of();

    public EnvironmentRegistryService(
            DeploymentEnvironmentRepository repository,
            EnvironmentProperties properties,
            ObjectProvider<TenantSecrets> tenantSecrets,
            ObjectProvider<AuditTrail> audit,
            EgressGuard egressGuard,
            HttpTransport httpTransport) {
        this.repository = repository;
        this.properties = properties;
        this.tenantSecrets = tenantSecrets;
        this.audit = audit;
        this.egressGuard = egressGuard;
        this.httpTransport = httpTransport;
    }

    @PostConstruct
    public synchronized void reload() {
        try {
            List<Snapshot> loaded = new ArrayList<>();
            for (DeploymentEnvironmentEntity row
                    : repository.findAll()) {
                loaded.add(snapshot(row));
            }
            snapshots = List.copyOf(loaded);
            LOG.info("Deployment environments: {} registered {}",
                    loaded.size(),
                    loaded.stream().map(Snapshot::host).toList());
        } catch (RuntimeException e) {
            // Table may not exist yet on a fresh dev database; the
            // registry stays empty and routing stays inactive in
            // auto mode. Forced-on mode still fails closed.
            LOG.warn("Deployment environment registry not loaded: {}",
                    e.getMessage());
            snapshots = List.of();
        }
    }

    /** True when an unknown host must be rejected. */
    public boolean routingActive() {
        if (properties.routingForcedOff()) {
            return false;
        }
        if (properties.routingForcedOn()) {
            return true;
        }
        return snapshots.stream().anyMatch(Snapshot::enabled);
    }

    /** Resolve a Host header value to its environment, if any. */
    public Optional<Snapshot> resolveHost(String hostHeader) {
        String host = normalizeHost(hostHeader);
        if (host == null) {
            return Optional.empty();
        }
        return snapshots.stream()
                .filter(s -> s.host().equals(host))
                .findFirst();
    }

    public static String normalizeHost(String hostHeader) {
        if (hostHeader == null || hostHeader.isBlank()) {
            return null;
        }
        String host = hostHeader.trim().toLowerCase(Locale.ROOT);
        if (host.startsWith("[")) {
            int end = host.indexOf(']');
            return end > 0 ? host.substring(1, end) : null;
        }
        int colon = host.indexOf(':');
        if (colon >= 0) {
            host = host.substring(0, colon);
        }
        while (host.endsWith(".")) {
            host = host.substring(0, host.length() - 1);
        }
        return host.isBlank() ? null : host;
    }

    public static boolean isLoopback(String host) {
        return "localhost".equals(host) || "::1".equals(host)
                || (host != null && host.startsWith("127."));
    }

    /** Snapshot for one tenant environment, if registered. */
    public Optional<Snapshot> find(String tenantId, String envKey) {
        if (tenantId == null || envKey == null) {
            return Optional.empty();
        }
        return snapshots.stream()
                .filter(s -> s.tenantId().equals(tenantId.trim())
                        && s.envKey().equals(envKey.trim()))
                .findFirst();
    }

    /**
     * Login client for one environment: the tenant profile stays
     * the base (claim mapping, preset, session settings); the
     * environment binding overrides only issuer, client, redirect,
     * scopes, audience and the write-only secret reference
     * (connection per tenant, environment as binding override).
     * Empty when the environment is missing, disabled or has no
     * login client of its own — callers fail closed instead of
     * exchanging a code at a different client.
     */
    public Optional<IdentityProperties.Oidc> loginOidc(
            String tenantId, String envKey,
            IdentityProperties.Oidc base) {
        Optional<Snapshot> found = find(tenantId, envKey);
        if (found.isEmpty() || !found.get().hasLoginClient()) {
            return Optional.empty();
        }
        Snapshot env = found.get();
        IdentityProperties.Oidc o = copyOidc(base);
        o.setIssuerUri(env.oidcIssuer());
        o.setDiscoveryUri(null);
        o.setJwkSetUri(null);
        o.setAuthorizationUri(null);
        o.setTokenUri(null);
        o.setUserInfoUri(null);
        o.setEndSessionUri(null);
        o.setIntrospectionUri(null);
        o.setClientId(env.oidcClientId());
        o.setClientSecretRef(env.oidcClientSecretRef());
        o.setRedirectUri(env.oidcRedirectUri() != null
                && !env.oidcRedirectUri().isBlank()
                ? env.oidcRedirectUri()
                : "https://" + env.host()
                        + "/api/identity/callback");
        if (env.oidcScopes() != null
                && !env.oidcScopes().isBlank()) {
            o.setScopes(env.oidcScopes());
        }
        o.setAudience(env.oidcAudience());
        o.setDefaultTenant(env.tenantId());
        return Optional.of(o);
    }

    private static IdentityProperties.Oidc copyOidc(
            IdentityProperties.Oidc base) {
        IdentityProperties.Oidc o = new IdentityProperties.Oidc();
        if (base == null) {
            return o;
        }
        o.setPreset(base.getPreset());
        o.setIssuerUri(base.getIssuerUri());
        o.setDiscoveryUri(base.getDiscoveryUri());
        o.setJwkSetUri(base.getJwkSetUri());
        o.setAuthorizationUri(base.getAuthorizationUri());
        o.setTokenUri(base.getTokenUri());
        o.setUserInfoUri(base.getUserInfoUri());
        o.setEndSessionUri(base.getEndSessionUri());
        o.setIntrospectionUri(base.getIntrospectionUri());
        o.setAudience(base.getAudience());
        o.setClientId(base.getClientId());
        o.setClientSecretRef(base.getClientSecretRef());
        o.setRedirectUri(base.getRedirectUri());
        o.setPostLogoutRedirectUri(base.getPostLogoutRedirectUri());
        o.setScopes(base.getScopes());
        o.setUserClaim(base.getUserClaim());
        o.setSubjectClaim(base.getSubjectClaim());
        o.setGroupsClaim(base.getGroupsClaim());
        o.setRolesClaim(base.getRolesClaim());
        o.setTenantClaim(base.getTenantClaim());
        o.setNameClaim(base.getNameClaim());
        o.setEmailClaim(base.getEmailClaim());
        o.setAllowedFeaturesClaim(base.getAllowedFeaturesClaim());
        o.setUserDefinitionClaim(base.getUserDefinitionClaim());
        o.setDefaultTenant(base.getDefaultTenant());
        o.setGroupMappings(base.getGroupMappings());
        o.setTenantMappings(base.getTenantMappings());
        o.setOpaqueTokenIntrospection(
                base.isOpaqueTokenIntrospection());
        o.setSessionCookieName(base.getSessionCookieName());
        o.setSessionCookieSecure(base.isSessionCookieSecure());
        o.setSessionCookieSameSite(base.getSessionCookieSameSite());
        o.setSessionTtlSeconds(base.getSessionTtlSeconds());
        o.setRefreshSkewSeconds(base.getRefreshSkewSeconds());
        o.setPublicPaths(base.getPublicPaths());
        return o;
    }

    public List<Map<String, Object>> list(String tenantId) {
        return repository
                .findByTenantIdOrderByEnvKeyAsc(tenant(tenantId))
                .stream().map(this::view).toList();
    }

    @Transactional
    public Map<String, Object> save(String tenantId, String envKey,
            EnvironmentSettings settings, String actor,
            Set<String> callerGroups) {
        String tenant = tenant(tenantId);
        String key = requireEnvKey(envKey);
        if (settings == null) {
            throw validation("Environment settings are required");
        }
        String hostPrefix = lower(settings.hostPrefix());
        if (hostPrefix == null) {
            hostPrefix = key;
        }
        String baseDomain = lower(settings.baseDomain());
        List<String> errors = new ArrayList<>();
        if (!DNS_LABEL.matcher(hostPrefix).matches()) {
            errors.add("hostPrefix must be one DNS label");
        }
        if (baseDomain == null || !validHostname(baseDomain)) {
            errors.add("baseDomain must be a hostname");
        }
        String host = hostPrefix + "." + baseDomain;
        String issuer = trim(settings.oidcIssuer());
        String clientId = trim(settings.oidcClientId());
        String redirect = trim(settings.oidcRedirectUri());
        String scopes = trim(settings.oidcScopes());
        String audience = trim(settings.oidcAudience());
        if (issuer != null) {
            if (!validIssuer(issuer)) {
                errors.add("oidcIssuer must be an https URL"
                        + " (http only for loopback)");
            }
            if (clientId == null) {
                errors.add("oidcClientId is required with an issuer");
            }
            if (scopes == null
                    || !List.of(scopes.split("\\s+"))
                            .contains("openid")) {
                errors.add("oidcScopes must include openid");
            }
        }
        if (redirect != null && !redirectOnHost(redirect, host)) {
            errors.add("oidcRedirectUri host must be the"
                    + " environment host " + host);
        }
        Map<String, List<String>> roleMapping =
                normalizeRoleMapping(settings.roleMapping(), errors);
        List<String> accessGroups =
                normalizeGroups(settings.accessGroups(), errors);
        List<String> adminGroups =
                normalizeGroups(settings.adminGroups(), errors);
        if (!errors.isEmpty()) {
            throw validation(String.join("; ", errors));
        }
        repository.findByHostPrefixAndBaseDomain(hostPrefix,
                        baseDomain)
                .filter(other -> !(other.getTenantId().equals(tenant)
                        && other.getEnvKey().equals(key)))
                .ifPresent(other -> {
                    throw new IdentityException(
                            ErrorCodes.ENV_CONFLICT, 409,
                            "Host " + host
                                    + " is already registered");
                });
        DeploymentEnvironmentEntity row = repository
                .findById(new DeploymentEnvironmentEntity.Key(
                        tenant, key))
                .orElseGet(DeploymentEnvironmentEntity::new);
        requireEnvAdmin(row, callerGroups);
        if (settings.expectedVersion() != null
                && row.getTenantId() != null
                && settings.expectedVersion() != row.getVersion()) {
            throw new IdentityException(ErrorCodes.ENV_CONFLICT,
                    409, "Environment was changed; reload first");
        }
        boolean created = row.getTenantId() == null;
        row.setTenantId(tenant);
        row.setEnvKey(key);
        row.setDisplayName(trim(settings.displayName()));
        row.setHostPrefix(hostPrefix);
        row.setBaseDomain(baseDomain);
        row.setProduction(Boolean.TRUE.equals(settings.production())
                || "prod".equals(key));
        row.setEnabled(!Boolean.FALSE.equals(settings.enabled()));
        row.setOidcIssuer(issuer);
        row.setOidcClientId(clientId);
        row.setOidcRedirectUri(redirect);
        row.setOidcScopes(scopes);
        row.setOidcAudience(audience);
        row.setRoleMappingJson(writeJson(roleMapping));
        row.setAccessGroups(String.join(",", accessGroups));
        row.setAdminGroups(String.join(",", adminGroups));
        if (Boolean.TRUE.equals(settings.clientSecretClear())) {
            deleteSecret(tenant, key);
            row.setOidcClientSecretRef(null);
        } else if (settings.clientSecret() != null
                && !settings.clientSecret().isBlank()) {
            row.setOidcClientSecretRef(storeSecret(tenant, key,
                    settings.clientSecret(), actor));
        }
        row.setVersion(row.getVersion() + 1);
        row.setUpdatedBy(actor);
        row.setUpdatedAt(Instant.now());
        repository.save(row);
        reload();
        recordAudit(tenant, actor,
                created ? "ENVIRONMENT_CREATED"
                        : "ENVIRONMENT_UPDATED",
                key, "host=" + host + " production="
                        + row.isProduction());
        return view(row);
    }

    @Transactional
    public void delete(String tenantId, String envKey, String actor,
            Set<String> callerGroups) {
        String tenant = tenant(tenantId);
        String key = requireEnvKey(envKey);
        DeploymentEnvironmentEntity row = requireRow(tenant, key);
        requireEnvAdmin(row, callerGroups);
        repository.delete(row);
        deleteSecret(tenant, key);
        reload();
        recordAudit(tenant, actor, "ENVIRONMENT_DELETED", key,
                "host=" + row.host());
    }

    /**
     * OIDC discovery probe for the environment's issuer: the
     * discovery document must name the same issuer and expose
     * authorization/token/jwks endpoints. No secret is sent.
     */
    @Transactional
    public Map<String, Object> testConnection(String tenantId,
            String envKey, String actor, Set<String> callerGroups) {
        String tenant = tenant(tenantId);
        String key = requireEnvKey(envKey);
        DeploymentEnvironmentEntity row = requireRow(tenant, key);
        requireEnvAdmin(row, callerGroups);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("envKey", key);
        boolean ok = false;
        String detail;
        if (row.getOidcIssuer() == null) {
            detail = "No OIDC issuer configured";
        } else {
            String url = stripSlash(row.getOidcIssuer())
                    + "/.well-known/openid-configuration";
            try {
                var target = egressGuard.checkOperator(url);
                HttpTransport.Response response = httpTransport.send(
                        target, "GET",
                        Map.of("Accept", "application/json"), null,
                        Duration.ofSeconds(5), Duration.ofSeconds(10));
                if (response.status() != 200) {
                    detail = "Discovery returned HTTP "
                            + response.status();
                } else {
                    JsonNode doc = mapper.readTree(response.body());
                    String docIssuer = text(doc, "issuer");
                    List<String> missing = new ArrayList<>();
                    for (String field : List.of(
                            "authorization_endpoint",
                            "token_endpoint", "jwks_uri")) {
                        if (text(doc, field) == null) {
                            missing.add(field);
                        }
                    }
                    if (docIssuer == null || !stripSlash(docIssuer)
                            .equals(stripSlash(
                                    row.getOidcIssuer()))) {
                        detail = "Discovery issuer does not match"
                                + " the configured issuer";
                    } else if (!missing.isEmpty()) {
                        detail = "Discovery is missing "
                                + String.join(", ", missing);
                    } else {
                        ok = true;
                        detail = "Discovery OK";
                        result.put("authorizationEndpoint",
                                text(doc, "authorization_endpoint"));
                        result.put("tokenEndpoint",
                                text(doc, "token_endpoint"));
                        result.put("jwksUri", text(doc, "jwks_uri"));
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                detail = "Discovery interrupted";
            } catch (Exception e) {
                detail = "Discovery failed: "
                        + e.getClass().getSimpleName();
            }
        }
        result.put("ok", ok);
        result.put("detail", detail);
        result.put("checkedAt", Instant.now().toString());
        row.setLastTestJson(writeJson(result));
        repository.save(row);
        recordAudit(tenant, actor, "ENVIRONMENT_OIDC_TESTED", key,
                ok ? "ok" : detail);
        return result;
    }

    /** Public banner view for the resolved environment. */
    public Map<String, Object> banner(Optional<Snapshot> resolved) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("routingActive", routingActive());
        body.put("resolved", resolved.isPresent());
        resolved.ifPresent(s -> {
            body.put("envKey", s.envKey());
            body.put("displayName", s.displayName());
            body.put("host", s.host());
            body.put("production", s.production());
        });
        return body;
    }

    public Map<String, Object> view(
            DeploymentEnvironmentEntity row) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("envKey", row.getEnvKey());
        body.put("displayName", row.getDisplayName());
        body.put("hostPrefix", row.getHostPrefix());
        body.put("baseDomain", row.getBaseDomain());
        body.put("host", row.host());
        body.put("production", row.isProduction());
        body.put("enabled", row.isEnabled());
        body.put("oidcIssuer", row.getOidcIssuer());
        body.put("oidcClientId", row.getOidcClientId());
        // Write-only secret: configured flag only, never the value
        // or the reference.
        body.put("clientSecretConfigured",
                row.getOidcClientSecretRef() != null);
        body.put("oidcRedirectUri", row.getOidcRedirectUri());
        body.put("oidcScopes", row.getOidcScopes());
        body.put("oidcAudience", row.getOidcAudience());
        body.put("roleMapping", parseRoleMapping(
                row.getRoleMappingJson()));
        body.put("accessGroups", parseGroups(row.getAccessGroups()));
        body.put("adminGroups", parseGroups(row.getAdminGroups()));
        body.put("version", row.getVersion());
        body.put("updatedBy", row.getUpdatedBy());
        body.put("updatedAt", row.getUpdatedAt() == null ? null
                : row.getUpdatedAt().toString());
        body.put("lastTest", parseJson(row.getLastTestJson()));
        return body;
    }

    private Snapshot snapshot(DeploymentEnvironmentEntity row) {
        return new Snapshot(row.getTenantId(), row.getEnvKey(),
                row.getDisplayName(), row.host(),
                row.isProduction(), row.isEnabled(),
                row.getOidcIssuer(), row.getOidcAudience(),
                parseRoleMapping(row.getRoleMappingJson()),
                parseGroups(row.getAccessGroups()),
                parseGroups(row.getAdminGroups()),
                row.getOidcClientId(), row.getOidcRedirectUri(),
                row.getOidcScopes(), row.getOidcClientSecretRef(),
                row.getVersion());
    }

    private void requireEnvAdmin(DeploymentEnvironmentEntity row,
            Set<String> callerGroups) {
        List<String> adminGroups = parseGroups(row.getAdminGroups());
        if (adminGroups.isEmpty()) {
            return;
        }
        Set<String> groups = callerGroups == null ? Set.of()
                : callerGroups;
        if (adminGroups.stream().noneMatch(groups::contains)) {
            throw new IdentityException(
                    ErrorCodes.ENV_ACCESS_DENIED, 403,
                    "Caller is not an admin of environment "
                            + row.getEnvKey());
        }
    }

    private DeploymentEnvironmentEntity requireRow(String tenant,
            String key) {
        return repository.findById(
                        new DeploymentEnvironmentEntity.Key(
                                tenant, key))
                .orElseThrow(() -> new IdentityException(
                        ErrorCodes.ENV_NOT_FOUND, 404,
                        "Environment not found"));
    }

    private String storeSecret(String tenant, String envKey,
            String value, String actor) {
        TenantSecrets secrets = tenantSecrets.getIfAvailable();
        if (secrets == null || !secrets.enabled()) {
            throw validation("Tenant secret store is not enabled;"
                    + " refusing to store a client secret");
        }
        String name = secretName(envKey);
        secrets.put(tenant, name, value, actor);
        return "secret://" + name;
    }

    private void deleteSecret(String tenant, String envKey) {
        TenantSecrets secrets = tenantSecrets.getIfAvailable();
        if (secrets == null || !secrets.enabled()) {
            return;
        }
        try {
            secrets.delete(tenant, secretName(envKey));
        } catch (RuntimeException ignored) {
            // Already gone: deletion stays idempotent.
        }
    }

    static String secretName(String envKey) {
        return "env-" + envKey + "-oidc-client-secret";
    }

    private void recordAudit(String tenant, String actor,
            String action, String envKey, String detail) {
        AuditTrail trail = audit.getIfAvailable();
        if (trail == null) {
            return;
        }
        try {
            trail.record(tenant, AuditDefaults.CONFIG, action,
                    actor, "deployment-environment", envKey,
                    "SUCCESS", detail);
        } catch (RuntimeException e) {
            LOG.warn("Environment audit failed: {}",
                    e.getMessage());
        }
    }

    private Map<String, List<String>> parseRoleMapping(
            String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            JsonNode node = mapper.readTree(json);
            Map<String, List<String>> mapping = new LinkedHashMap<>();
            node.properties().forEach(entry -> {
                List<String> targets = new ArrayList<>();
                entry.getValue().forEach(v -> targets.add(
                        v.asString()));
                mapping.put(entry.getKey(), List.copyOf(targets));
            });
            return Map.copyOf(mapping);
        } catch (Exception e) {
            return Map.of();
        }
    }

    private Object parseJson(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return mapper.readValue(json, Object.class);
        } catch (Exception e) {
            return null;
        }
    }

    private String writeJson(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (Exception e) {
            throw validation("Value is not serializable");
        }
    }

    private static Map<String, List<String>> normalizeRoleMapping(
            Map<String, List<String>> input, List<String> errors) {
        Map<String, List<String>> mapping = new LinkedHashMap<>();
        if (input == null) {
            return mapping;
        }
        input.forEach((source, targets) -> {
            String from = trim(source);
            List<String> to = normalizeGroups(targets, errors);
            if (from == null
                    || !GROUP_NAME.matcher(from).matches()) {
                errors.add("roleMapping source group is invalid");
            } else if (!to.isEmpty()) {
                mapping.put(from, to);
            }
        });
        return mapping;
    }

    private static List<String> normalizeGroups(
            List<String> input, List<String> errors) {
        Set<String> groups = new LinkedHashSet<>();
        if (input != null) {
            for (String value : input) {
                String group = trim(value);
                if (group == null) {
                    continue;
                }
                if (!GROUP_NAME.matcher(group).matches()) {
                    errors.add("Group name is invalid: " + group);
                } else {
                    groups.add(group);
                }
            }
        }
        return List.copyOf(groups);
    }

    static List<String> parseGroups(String csv) {
        if (csv == null || csv.isBlank()) {
            return List.of();
        }
        List<String> groups = new ArrayList<>();
        for (String part : csv.split(",")) {
            String group = part.trim();
            if (!group.isEmpty()) {
                groups.add(group);
            }
        }
        return List.copyOf(groups);
    }

    private static boolean validHostname(String host) {
        if (host.length() > 253 || !host.contains(".")) {
            return "localhost".equals(host);
        }
        for (String label : host.split("\\.")) {
            if (!DNS_LABEL.matcher(label).matches()) {
                return false;
            }
        }
        return true;
    }

    private static boolean validIssuer(String issuer) {
        try {
            URI uri = URI.create(issuer);
            if (uri.getHost() == null || uri.getUserInfo() != null
                    || uri.getFragment() != null) {
                return false;
            }
            return "https".equalsIgnoreCase(uri.getScheme())
                    || ("http".equalsIgnoreCase(uri.getScheme())
                            && isLoopback(uri.getHost()
                                    .toLowerCase(Locale.ROOT)));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static boolean redirectOnHost(String redirect,
            String host) {
        try {
            URI uri = URI.create(redirect);
            if (uri.getHost() == null
                    || !host.equals(uri.getHost()
                            .toLowerCase(Locale.ROOT))) {
                return false;
            }
            return "https".equalsIgnoreCase(uri.getScheme())
                    || ("http".equalsIgnoreCase(uri.getScheme())
                            && isLoopback(host));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static String tenant(String tenantId) {
        return tenantId == null || tenantId.isBlank() ? "default"
                : tenantId.trim();
    }

    private static String requireEnvKey(String envKey) {
        String key = lower(envKey);
        if (key == null || !ENV_KEY.matcher(key).matches()) {
            throw validation("envKey must match"
                    + " [a-z][a-z0-9-]{0,31}");
        }
        return key;
    }

    private static IdentityException validation(String message) {
        return new IdentityException(ErrorCodes.VALIDATION, 400,
                message);
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value == null || value.isNull() ? null
                : value.asString();
    }

    static String stripSlash(String value) {
        String result = value.trim();
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }

    private static String trim(String value) {
        return value == null || value.isBlank() ? null
                : value.trim();
    }

    private static String lower(String value) {
        String trimmed = trim(value);
        return trimmed == null ? null
                : trimmed.toLowerCase(Locale.ROOT);
    }
}
