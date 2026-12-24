package com.example.spike.identity.directory;

import java.util.List;
import java.util.Locale;

import com.example.spike.identity.admin.IdentityProviderSettings;
import com.example.spike.identity.admin.TenantProviderRegistry;
import com.example.spike.identity.mapping.GroupMappingService;
import com.example.spike.secrets.api.SecretResolver;
import com.example.spike.web.api.EgressGuard;
import com.example.spike.web.api.HttpTransport;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * Per-tenant directory routing, fail-closed.
 *
 * <p>A tenant's directory source comes from its own DB provider
 * settings ({@code directoryType} + {@code directory*} connection
 * fields). The env/global directory serves only its configured
 * tenant. A tenant that names an external directory type without its
 * own complete connection config is refused — the global directory
 * is never stamped into another tenant (the previous behaviour:
 * directoryType selected a singleton provider whose config was
 * global, so tenant B naming "keycloak" received tenant A's realm
 * users/groups/roles in the picker and in sync).
 *
 * <p>Tenant-authored connection config gets a dedicated provider
 * instance with tenant-scoped secret resolution (binding for
 * tenant + exact destination, purpose identity-directory); operator
 * env config keeps the singleton providers.
 */
@Service
public class TenantDirectoryResolver {

    /** provider null = local/config directory for this tenant. */
    public record Resolved(String type, IdentityDirectoryProvider provider,
                           boolean tenantConfigured, String fingerprint) {
        public boolean isLocal() {
            return provider == null
                    || DirectoryProperties.TYPE_LOCAL.equals(type);
        }
    }

    private final DirectoryProperties global;
    private final List<IdentityDirectoryProvider> singletons;
    private final TenantProviderRegistry registry;
    private final DirectoryHttp http;
    private final HttpTransport transport;
    private final SecretResolver secrets;
    private final EgressGuard egressGuard;
    private final ObjectProvider<GroupMappingService> groupMappings;

    public TenantDirectoryResolver(DirectoryProperties global,
            List<IdentityDirectoryProvider> singletons,
            ObjectProvider<TenantProviderRegistry> registry,
            DirectoryHttp http, HttpTransport transport,
            SecretResolver secrets, EgressGuard egressGuard,
            ObjectProvider<GroupMappingService> groupMappings) {
        this.global = global;
        this.singletons = singletons;
        this.registry = registry == null ? null : registry.getIfAvailable();
        this.http = http;
        this.transport = transport;
        this.secrets = secrets;
        this.egressGuard = egressGuard;
        this.groupMappings = groupMappings;
    }

    public String globalTenant() {
        return LocalConfigDirectoryProvider.effective(global.getTenantId());
    }

    /**
     * Resolve the directory for one tenant. Throws
     * {@link DirectoryException} when the tenant configured an
     * external source without a complete per-tenant connection
     * (fail-closed; callers must not fall back to another tenant's
     * directory or to seed data).
     */
    public Resolved resolve(String tenantId) {
        String tenant = LocalConfigDirectoryProvider.effective(tenantId);
        IdentityProviderSettings settings = tenantSettings(tenant);
        String type = settings == null ? null
                : norm(settings.directoryType());
        if (type == null) {
            if (!tenant.equals(globalTenant())) {
                return local();
            }
            type = global.normalizedType();
            return DirectoryProperties.TYPE_LOCAL.equals(type) ? local()
                    : new Resolved(type, singleton(type), false,
                            "global:" + type);
        }
        if (DirectoryProperties.TYPE_LOCAL.equals(type)) {
            return local();
        }
        if (DirectoryProperties.TYPE_SCIM.equals(type)) {
            // SCIM read model is stored per tenant and provisioners
            // are bound per tenant; reading it for this tenant is
            // already tenant-scoped.
            return new Resolved(type, singleton(type), true,
                    "scim:" + tenant);
        }
        if (hasTenantConfig(type, settings)) {
            return new Resolved(type,
                    tenantProvider(tenant, type, settings), true,
                    fingerprint(tenant, type, settings));
        }
        if (tenant.equals(globalTenant())
                && type.equals(global.normalizedType())) {
            return new Resolved(type, singleton(type), false,
                    "global:" + type);
        }
        throw new DirectoryException("Tenant " + tenant
                + " directory source '" + type + "' has no per-tenant"
                + " directory connection config; refusing to serve"
                + " the global directory to another tenant");
    }

    /** Settings only when the tenant has its own DB provider config. */
    private IdentityProviderSettings tenantSettings(String tenant) {
        if (registry == null) {
            return null;
        }
        return registry.forTenant(tenant)
                .filter(TenantProviderRegistry.TenantProvider::isDb)
                .map(TenantProviderRegistry.TenantProvider::settings)
                .orElse(null);
    }

    /** Complete per-tenant connection config for the type? */
    public static boolean hasTenantConfig(String type,
                                          IdentityProviderSettings s) {
        if (s == null || type == null) {
            return false;
        }
        return switch (type) {
            case DirectoryProperties.TYPE_KEYCLOAK ->
                    present(s.directoryBaseUrl())
                            && present(s.directoryRealm())
                            && ((present(s.directoryClientId())
                                    && present(s.directoryClientSecretRef()))
                                || (present(s.directoryUsername())
                                    && present(s.directoryPasswordRef())));
            case DirectoryProperties.TYPE_OKTA ->
                    present(s.directoryBaseUrl())
                            && present(s.directoryApiTokenRef());
            case DirectoryProperties.TYPE_WSO2 ->
                    present(s.directoryBaseUrl())
                            && (present(s.directoryApiTokenRef())
                                || (present(s.directoryTokenUrl())
                                    && present(s.directoryClientId())
                                    && present(s.directoryClientSecretRef())));
            case DirectoryProperties.TYPE_ENTRA ->
                    present(s.directoryRealm())
                            && present(s.directoryClientId())
                            && present(s.directoryClientSecretRef());
            case DirectoryProperties.TYPE_COGNITO ->
                    present(s.directoryRegion())
                            && present(s.directoryUserPoolId())
                            && present(s.directoryAccessKeyRef())
                            && present(s.directorySecretKeyRef());
            // LDAP per-tenant connection config is not modelled yet
            // (bind/base/filter attributes); fail closed instead of
            // sharing the global LDAP directory across tenants.
            default -> false;
        };
    }

    private IdentityDirectoryProvider tenantProvider(String tenant,
            String type, IdentityProviderSettings s) {
        DirectoryProperties props = new DirectoryProperties();
        props.setType(type);
        props.setTenantId(tenant);
        props.setCacheTtlSeconds(global.getCacheTtlSeconds());
        DirectoryHttp tenantHttp = http.forTenant(tenant);
        return switch (type) {
            case DirectoryProperties.TYPE_KEYCLOAK -> {
                var cfg = props.getKeycloak();
                cfg.setBaseUrl(trim(s.directoryBaseUrl()));
                cfg.setRealm(trim(s.directoryRealm()));
                cfg.setClientId(trim(s.directoryClientId()));
                cfg.setClientSecretRef(trim(s.directoryClientSecretRef()));
                cfg.setUsername(trim(s.directoryUsername()));
                cfg.setPasswordRef(trim(s.directoryPasswordRef()));
                cfg.setPageSize(global.getKeycloak().getPageSize());
                cfg.setDeltaEnabled(global.getKeycloak().isDeltaEnabled());
                yield new KeycloakDirectoryProvider(props, tenantHttp,
                        transport);
            }
            case DirectoryProperties.TYPE_OKTA -> {
                var cfg = props.getOkta();
                cfg.setBaseUrl(trim(s.directoryBaseUrl()));
                cfg.setApiTokenRef(trim(s.directoryApiTokenRef()));
                cfg.setPageSize(global.getOkta().getPageSize());
                cfg.setDeltaEnabled(global.getOkta().isDeltaEnabled());
                yield new OktaDirectoryProvider(props, transport, secrets,
                        egressGuard, tenant);
            }
            case DirectoryProperties.TYPE_WSO2 -> {
                var cfg = props.getWso2();
                cfg.setBaseUrl(trim(s.directoryBaseUrl()));
                cfg.setTokenUrl(trim(s.directoryTokenUrl()));
                cfg.setClientId(trim(s.directoryClientId()));
                cfg.setClientSecretRef(trim(s.directoryClientSecretRef()));
                cfg.setBearerTokenRef(trim(s.directoryApiTokenRef()));
                cfg.setPageSize(global.getWso2().getPageSize());
                cfg.setDeltaEnabled(global.getWso2().isDeltaEnabled());
                yield new Wso2ScimDirectoryProvider(props, tenantHttp);
            }
            case DirectoryProperties.TYPE_ENTRA -> {
                var cfg = props.getEntra();
                cfg.setTenantId(trim(s.directoryRealm()));
                cfg.setClientId(trim(s.directoryClientId()));
                cfg.setClientSecretRef(trim(s.directoryClientSecretRef()));
                cfg.setTokenUrl(trim(s.directoryTokenUrl()));
                if (present(s.directoryBaseUrl())) {
                    cfg.setGraphBaseUrl(trim(s.directoryBaseUrl()));
                }
                cfg.setPageSize(global.getEntra().getPageSize());
                cfg.setDeltaEnabled(global.getEntra().isDeltaEnabled());
                cfg.setManagerBatch(global.getEntra().isManagerBatch());
                yield new EntraGraphDirectoryProvider(props, tenantHttp,
                        groupMappings);
            }
            case DirectoryProperties.TYPE_COGNITO -> {
                var cfg = props.getCognito();
                cfg.setRegion(trim(s.directoryRegion()));
                cfg.setUserPoolId(trim(s.directoryUserPoolId()));
                cfg.setAccessKeyRef(trim(s.directoryAccessKeyRef()));
                cfg.setSecretKeyRef(trim(s.directorySecretKeyRef()));
                cfg.setPageSize(global.getCognito().getPageSize());
                yield new CognitoDirectoryProvider(props, secrets, tenant);
            }
            default -> throw new DirectoryException(
                    "Unknown directory type: " + type);
        };
    }

    private Resolved local() {
        return new Resolved(DirectoryProperties.TYPE_LOCAL, null, false,
                "local");
    }

    private IdentityDirectoryProvider singleton(String type) {
        return singletons.stream().filter(p -> p.source().equals(type))
                .findFirst()
                .orElseThrow(() -> new DirectoryException(
                        "Unknown directory type: " + type
                                + " (known: " + global.knownTypes() + ")"));
    }

    /** Cache identity: tenant + endpoint + realm/pool + client +
     *  secret reference name (never a secret value). */
    private String fingerprint(String tenant, String type,
                               IdentityProviderSettings s) {
        return String.join("|", tenant, type,
                str(s.directoryBaseUrl()), str(s.directoryRealm()),
                str(s.directoryClientId()),
                str(s.directoryClientSecretRef()),
                str(s.directoryUsername()), str(s.directoryPasswordRef()),
                str(s.directoryApiTokenRef()), str(s.directoryRegion()),
                str(s.directoryUserPoolId()));
    }

    private static String norm(String value) {
        return value == null || value.isBlank() ? null
                : value.trim().toLowerCase(Locale.ROOT);
    }

    private static boolean present(String value) {
        return value != null && !value.isBlank();
    }

    private static String trim(String value) {
        return present(value) ? value.trim() : null;
    }

    private static String str(String value) {
        return value == null ? "" : value.trim();
    }
}
