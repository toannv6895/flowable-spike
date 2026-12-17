package com.example.spike.identity.admin;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import com.example.spike.identity.application.IdentityProperties;
import com.example.spike.identity.domain.IdentityDefaults;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/**
 * Per-tenant identity provider routing. Every tenant with an active DB
 * provider config gets its own OIDC settings (issuer/client/claims/
 * directory source); the env config remains the default-tenant
 * fallback. Login discovery resolves a hint — email (domain match),
 * org handle, or tenant id — to that tenant's provider; Bearer tokens
 * resolve by issuer; sessions/refresh resolve by tenant. Reloaded on
 * activate/rollback so a provider switch applies at runtime without
 * restart, per tenant (activating tenant A no longer hijacks tenant B).
 */
@Service
public class TenantProviderRegistry {
    private static final Logger LOG = LoggerFactory.getLogger(TenantProviderRegistry.class);

    public record TenantProvider(String tenantId, IdentityProviderSettings settings,
                                 IdentityProperties.Oidc oidc, String source) {
        public boolean isDb() { return "db".equals(source); }
        public String issuer() {
            return oidc == null ? null : trim(oidc.getIssuerUri());
        }
    }

    private final IdentityProperties properties;
    private final IdentityProviderConfigRepository configs;
    private final ObjectMapper mapper = new ObjectMapper();
    private final IdentityProviderSettings envSettings;
    private final IdentityProperties.Oidc envOidcBase;
    private volatile Map<String, TenantProvider> byTenant = Map.of();

    public TenantProviderRegistry(IdentityProperties properties,
                                  IdentityProviderConfigRepository configs) {
        this.properties = properties;
        this.configs = configs;
        this.envSettings = IdentityProviderSettings.from(properties);
        this.envOidcBase = envSettings.toOidc(properties.getOidc());
    }

    @PostConstruct
    public synchronized void reload() {
        Map<String, TenantProvider> loaded = new LinkedHashMap<>();
        try {
            for (IdentityProviderConfigEntity entity : configs.findAll()) {
                if (entity.getActiveJson() == null) {
                    continue;
                }
                try {
                    IdentityProviderSettings settings = mapper.readValue(
                            entity.getActiveJson(), IdentityProviderSettings.class);
                    IdentityProperties.Oidc oidc = settings.toOidc(envOidcBase);
                    if (oidc.getDefaultTenant() == null
                            || oidc.getDefaultTenant().isBlank()) {
                        // A tenant's own provider defaults to that tenant,
                        // otherwise callback/Bearer tenant checks 403
                        // unless the admin also filled defaultTenant.
                        oidc.setDefaultTenant(entity.getTenantId());
                    }
                    loaded.put(entity.getTenantId(), new TenantProvider(
                            entity.getTenantId(), settings, oidc, "db"));
                } catch (Exception e) {
                    LOG.warn("Identity provider config unreadable tenant={}: {}",
                            entity.getTenantId(), e.getMessage());
                }
            }
        } catch (RuntimeException e) {
            LOG.warn("Identity provider registry not loaded, env fallback: {}",
                    e.getMessage());
        }
        byTenant = Map.copyOf(loaded);
        LOG.info("Identity provider registry: {} tenant provider(s) {}",
                loaded.size(), loaded.keySet());
    }

    public List<TenantProvider> all() {
        List<TenantProvider> all = new ArrayList<>(byTenant.values());
        if (!byTenant.containsKey(IdentityDefaults.DEFAULT_TENANT)) {
            all.add(envProvider());
        }
        return all;
    }

    public TenantProvider envProvider() {
        return new TenantProvider(IdentityDefaults.DEFAULT_TENANT, envSettings,
                properties.getOidc(), "env");
    }

    /** Provider for a tenant: its DB config, else env for default, else empty. */
    public Optional<TenantProvider> forTenant(String tenantId) {
        String tenant = tenantId == null || tenantId.isBlank()
                ? IdentityDefaults.DEFAULT_TENANT : tenantId.trim();
        TenantProvider db = byTenant.get(tenant);
        if (db != null) {
            return Optional.of(db);
        }
        return IdentityDefaults.DEFAULT_TENANT.equals(tenant)
                ? Optional.of(envProvider()) : Optional.empty();
    }

    /** Provider whose issuer matches a token's iss claim. */
    public Optional<TenantProvider> forIssuer(String issuer) {
        if (issuer == null || issuer.isBlank()) {
            return Optional.empty();
        }
        String wanted = stripSlash(issuer.trim());
        for (TenantProvider provider : all()) {
            String candidate = provider.issuer();
            if (candidate != null && wanted.equals(stripSlash(candidate))) {
                return Optional.of(provider);
            }
        }
        return Optional.empty();
    }

    /**
     * Tenant discovery for login: hint is an email (domain matched
     * against emailDomains), an org handle, or a tenant id. Empty hint
     * resolves to the default tenant provider. Unknown hint = empty
     * (caller decides: 404 discovery vs default login).
     */
    public Optional<TenantProvider> discover(String hint) {
        if (hint == null || hint.isBlank()) {
            return forTenant(IdentityDefaults.DEFAULT_TENANT);
        }
        String value = hint.trim();
        String lower = value.toLowerCase(Locale.ROOT);
        if (value.contains("@")) {
            String domain = lower.substring(lower.lastIndexOf('@') + 1);
            for (TenantProvider provider : byTenant.values()) {
                if (domains(provider.settings()).contains(domain)) {
                    return Optional.of(provider);
                }
            }
            return Optional.empty();
        }
        for (TenantProvider provider : byTenant.values()) {
            String handle = provider.settings().orgHandle();
            if (handle != null && handle.trim().equalsIgnoreCase(value)) {
                return Optional.of(provider);
            }
        }
        return forTenant(value);
    }

    /** Directory source type configured for a tenant, or null = global. */
    public String directoryTypeFor(String tenantId) {
        return forTenant(tenantId)
                .map(p -> trim(p.settings().directoryType()))
                .orElse(null);
    }

    public boolean hasMultipleProviders() {
        return byTenant.size() > 1
                || (byTenant.size() == 1
                        && !byTenant.containsKey(IdentityDefaults.DEFAULT_TENANT));
    }

    private List<String> domains(IdentityProviderSettings settings) {
        if (settings == null || settings.emailDomains() == null) {
            return List.of();
        }
        List<String> domains = new ArrayList<>();
        for (String part : settings.emailDomains().split("[,\\s]+")) {
            String domain = part.trim().toLowerCase(Locale.ROOT);
            if (domain.startsWith("@")) {
                domain = domain.substring(1);
            }
            if (!domain.isBlank()) {
                domains.add(domain);
            }
        }
        return domains;
    }

    private static String stripSlash(String value) {
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }

    private static String trim(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
