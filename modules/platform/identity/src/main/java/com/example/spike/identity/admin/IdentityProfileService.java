package com.example.spike.identity.admin;

import com.example.spike.identity.application.IdentityProperties;
import com.example.spike.identity.environment
        .EnvironmentRegistryService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * IdentityProfile: the versioned, tenant-scoped identity
 * connection read model. One profile per tenant (the provider
 * config draft/active/previous lifecycle already versions it);
 * deployment environments are binding overrides on top of the
 * profile, never a copied profile per environment. Clients are
 * reported separately — login, directory, resource — and no
 * secret value or secret reference ever leaves this view, only
 * whether one is configured. The content hash freezes the
 * active profile shape (secret references reduced to a boolean)
 * so an admin can prove which profile version is live.
 */
@Service
public class IdentityProfileService {

    private final IdentityProperties properties;
    private final IdentityProviderConfigRepository configs;
    private final ObjectProvider<EnvironmentRegistryService>
            environments;
    private final ObjectMapper mapper = new ObjectMapper();

    public IdentityProfileService(IdentityProperties properties,
            IdentityProviderConfigRepository configs,
            ObjectProvider<EnvironmentRegistryService>
                    environments) {
        this.properties = properties;
        this.configs = configs;
        this.environments = environments;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> profile(String tenantId) {
        String tenant = tenantId == null || tenantId.isBlank()
                ? "default" : tenantId.trim();
        var entity = configs.findByTenantId(tenant).orElse(null);
        IdentityProviderSettings active = entity != null
                && entity.getActiveJson() != null
                ? read(entity.getActiveJson()) : null;
        IdentityProviderSettings effective = active != null
                ? active : IdentityProviderSettings.from(properties);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("tenantId", tenant);
        body.put("version", entity == null ? 0
                : entity.getVersion());
        body.put("status", entity == null ? "ENV"
                : entity.getStatus());
        body.put("source", active != null ? "db" : "env");
        body.put("hasDraft", entity != null
                && entity.getDraftJson() != null);
        body.put("hasPrevious", entity != null
                && entity.getPreviousActiveJson() != null);
        body.put("contentHash", contentHash(effective));
        body.put("mode", effective.mode());
        body.put("preset", effective.preset());
        body.put("loginClient", loginClient(effective));
        body.put("directoryClient", directoryClient(effective));
        body.put("resourceServer", resourceServer(effective));
        body.put("claimMapping", claimMapping(effective));
        body.put("environments", environmentBindings(tenant));
        body.put("updatedBy", entity == null ? null
                : entity.getUpdatedBy());
        body.put("updatedAt", entity == null
                || entity.getUpdatedAt() == null ? null
                : entity.getUpdatedAt().toString());
        return body;
    }

    private Map<String, Object> loginClient(
            IdentityProviderSettings s) {
        Map<String, Object> client = new LinkedHashMap<>();
        client.put("issuerUri", s.issuerUri());
        client.put("clientId", s.clientId());
        client.put("redirectUri", s.redirectUri());
        client.put("postLogoutRedirectUri",
                s.postLogoutRedirectUri());
        client.put("scopes", s.scopes());
        client.put("secretConfigured",
                configured(s.clientSecretRef()));
        return client;
    }

    private Map<String, Object> directoryClient(
            IdentityProviderSettings s) {
        Map<String, Object> client = new LinkedHashMap<>();
        client.put("type", s.directoryType());
        client.put("baseUrl", s.directoryBaseUrl());
        client.put("realm", s.directoryRealm());
        client.put("clientId", s.directoryClientId());
        client.put("secretConfigured",
                configured(s.directoryClientSecretRef())
                        || configured(s.directoryPasswordRef())
                        || configured(s.directoryApiTokenRef())
                        || configured(s.directoryAccessKeyRef())
                        || configured(s.directorySecretKeyRef()));
        return client;
    }

    private Map<String, Object> resourceServer(
            IdentityProviderSettings s) {
        Map<String, Object> resource = new LinkedHashMap<>();
        resource.put("audience", s.audience());
        resource.put("opaqueTokenIntrospection",
                s.opaqueTokenIntrospection());
        return resource;
    }

    private Map<String, Object> claimMapping(
            IdentityProviderSettings s) {
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("user", s.userClaim());
        claims.put("groups", s.groupsClaim());
        claims.put("roles", s.rolesClaim());
        claims.put("tenant", s.tenantClaim());
        claims.put("name", s.nameClaim());
        claims.put("email", s.emailClaim());
        return claims;
    }

    private List<Map<String, Object>> environmentBindings(
            String tenant) {
        EnvironmentRegistryService registry =
                environments == null ? null
                        : environments.getIfAvailable();
        if (registry == null) {
            return List.of();
        }
        return registry.list(tenant).stream().map(env -> {
            Map<String, Object> binding = new LinkedHashMap<>();
            binding.put("envKey", env.get("envKey"));
            binding.put("host", env.get("host"));
            binding.put("enabled", env.get("enabled"));
            binding.put("production", env.get("production"));
            binding.put("version", env.get("version"));
            binding.put("issuerUri", env.get("oidcIssuer"));
            binding.put("clientId", env.get("oidcClientId"));
            binding.put("redirectUri",
                    env.get("oidcRedirectUri"));
            binding.put("audience", env.get("oidcAudience"));
            binding.put("secretConfigured",
                    env.get("clientSecretConfigured"));
            binding.put("loginByHost",
                    Boolean.TRUE.equals(env.get("enabled"))
                            && env.get("oidcIssuer") != null
                            && env.get("oidcClientId") != null);
            return binding;
        }).toList();
    }

    private static boolean configured(String ref) {
        return ref != null && !ref.isBlank();
    }

    private IdentityProviderSettings read(String json) {
        try {
            return mapper.readValue(json,
                    IdentityProviderSettings.class);
        } catch (Exception e) {
            return IdentityProviderSettings.from(properties);
        }
    }

    /** Hash of the profile shape; secret refs count as booleans. */
    static String contentHash(IdentityProviderSettings s) {
        String canonical = String.join("\n",
                text(s.mode()), text(s.preset()),
                text(s.issuerUri()), text(s.discoveryUri()),
                text(s.audience()), text(s.clientId()),
                String.valueOf(configured(s.clientSecretRef())),
                text(s.redirectUri()),
                text(s.postLogoutRedirectUri()), text(s.scopes()),
                text(s.userClaim()), text(s.groupsClaim()),
                text(s.rolesClaim()), text(s.tenantClaim()),
                text(s.directoryType()),
                text(s.directoryBaseUrl()),
                text(s.directoryRealm()),
                text(s.directoryClientId()),
                String.valueOf(configured(
                        s.directoryClientSecretRef())),
                text(s.emailDomains()), text(s.orgHandle()));
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(
                            StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String text(String value) {
        return value == null ? "" : value.trim();
    }
}
