package com.example.spike;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.identity.admin.IdentityProfileService;
import com.example.spike.identity.admin.IdentityProviderConfigEntity;
import com.example.spike.identity.admin.IdentityProviderConfigRepository;
import com.example.spike.identity.application.IdentityClaimMapper;
import com.example.spike.identity.application.IdentityProperties;
import com.example.spike.identity.application.OidcClientService;
import com.example.spike.identity.domain.IdentityException;
import com.example.spike.identity.environment
        .DeploymentEnvironmentEntity;
import com.example.spike.identity.environment
        .DeploymentEnvironmentRepository;
import com.example.spike.identity.environment.EnvironmentProperties;
import com.example.spike.identity.environment
        .EnvironmentRegistryService;
import com.example.spike.identity.environment.EnvironmentSettings;
import com.example.spike.identity.session.ClusterSessionStore;
import com.example.spike.secrets.api.SecretResolver;
import com.example.spike.secrets.api.TenantSecrets;
import com.example.spike.web.api.HttpTransport;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/**
 * QA assurance lát hẹp control plane: IdentityProfile version
 * hoá trong tenant + login theo host. Oracle: environment là
 * binding override (issuer/client/redirect/scopes/audience),
 * claim mapping kế thừa profile tenant; env thiếu/tắt thì
 * fail-closed; callback lệch environment bị chặn trước token
 * exchange; profile không bao giờ lộ secret value/reference.
 */
class IdentityProfileHostLoginQaTest {

    private final Map<String, DeploymentEnvironmentEntity> rows =
            new LinkedHashMap<>();
    private EnvironmentRegistryService registry;

    private static <T> ObjectProvider<T> provider(T value) {
        return new ObjectProvider<>() {
            @Override public T getObject(Object... args) {
                return value;
            }
            @Override public T getIfAvailable() { return value; }
            @Override public T getIfUnique() { return value; }
            @Override public T getObject() { return value; }
        };
    }

    @BeforeEach
    void setUp() {
        DeploymentEnvironmentRepository repository =
                mock(DeploymentEnvironmentRepository.class);
        when(repository.findAll()).thenAnswer(inv ->
                new ArrayList<>(rows.values()));
        when(repository.findById(any())).thenAnswer(inv -> {
            DeploymentEnvironmentEntity.Key key =
                    inv.getArgument(0);
            return Optional.ofNullable(rows.get(
                    key.tenantId + "/" + key.envKey));
        });
        when(repository.findByTenantIdOrderByEnvKeyAsc(any()))
                .thenAnswer(inv -> rows.values().stream()
                        .filter(r -> r.getTenantId()
                                .equals(inv.getArgument(0)))
                        .toList());
        when(repository.findByHostPrefixAndBaseDomain(any(), any()))
                .thenAnswer(inv -> rows.values().stream()
                        .filter(r -> r.getHostPrefix()
                                        .equals(inv.getArgument(0))
                                && r.getBaseDomain()
                                        .equals(inv.getArgument(1)))
                        .findFirst());
        when(repository.save(any())).thenAnswer(inv -> {
            DeploymentEnvironmentEntity row = inv.getArgument(0);
            rows.put(row.getTenantId() + "/" + row.getEnvKey(),
                    row);
            return row;
        });
        TenantSecrets secrets = mock(TenantSecrets.class);
        when(secrets.enabled()).thenReturn(true);
        when(secrets.put(any(), any(), any(), any())).thenAnswer(
                inv -> new TenantSecrets.Metadata(
                        inv.getArgument(1), 1, "test", "test",
                        null, null));
        HttpTransport transport = (method, url, headers, body) ->
                new HttpTransport.Response(200, "{}");
        registry = new EnvironmentRegistryService(repository,
                new EnvironmentProperties(), provider(secrets),
                provider(mock(AuditTrail.class)),
                IdentityStubEgress.guard("idp.example.com"),
                transport);
        registry.save("acme", "prod", new EnvironmentSettings(
                "Production", "app", "acme.example.com", true,
                true, "https://idp.example.com/realms/acme",
                "acme-web", "env-secret-value",
                false,
                "https://app.acme.example.com/api/identity/callback",
                "openid profile email", "acme-api",
                Map.of(), List.of(), List.of(), null),
                "admin1", Set.of("admin"));
    }

    private IdentityProperties.Oidc tenantBase() {
        IdentityProperties.Oidc base =
                new IdentityProperties.Oidc();
        base.setPreset("keycloak");
        base.setIssuerUri("https://tenant-idp.example.com");
        base.setClientId("tenant-client");
        base.setRedirectUri("https://tenant.example.com/cb");
        base.setGroupsClaim("groups");
        base.setUserClaim("preferred_username");
        base.setDefaultTenant("acme");
        return base;
    }

    @Test
    void loginOidcOverridesBindingKeepsTenantClaims() {
        var oidc = registry.loginOidc("acme", "prod",
                tenantBase()).orElseThrow();
        assertEquals("https://idp.example.com/realms/acme",
                oidc.getIssuerUri());
        assertEquals("acme-web", oidc.getClientId());
        assertEquals(
                "https://app.acme.example.com/api/identity/callback",
                oidc.getRedirectUri());
        assertEquals("acme-api", oidc.getAudience());
        assertEquals("secret://env-prod-oidc-client-secret",
                oidc.getClientSecretRef());
        // Claim mapping kế thừa profile tenant, không nhân bản.
        assertEquals("groups", oidc.getGroupsClaim());
        assertEquals("preferred_username", oidc.getUserClaim());
        assertEquals("acme", oidc.getDefaultTenant());
        // Base không bị sửa tại chỗ.
        assertEquals("tenant-client",
                tenantBase().getClientId());
    }

    @Test
    void loginOidcFailClosedForMissingOrDisabledEnv() {
        assertTrue(registry.loginOidc("acme", "nope",
                tenantBase()).isEmpty());
        assertTrue(registry.loginOidc("other", "prod",
                tenantBase()).isEmpty());
        registry.save("acme", "prod", new EnvironmentSettings(
                "Production", "app", "acme.example.com", true,
                false, "https://idp.example.com/realms/acme",
                "acme-web", null, false,
                "https://app.acme.example.com/api/identity/callback",
                "openid profile", "acme-api",
                Map.of(), List.of(), List.of(), null),
                "admin1", Set.of("admin"));
        assertTrue(registry.loginOidc("acme", "prod",
                tenantBase()).isEmpty());
    }

    @Test
    void profileVersionedNoSecretLeak() {
        IdentityProperties properties = new IdentityProperties();
        properties.getOidc().setIssuerUri(
                "https://idp.example.com/realms/acme");
        properties.getOidc().setClientId("acme-web");
        properties.getOidc().setClientSecretRef(
                "secret://tenant-login-secret");
        IdentityProviderConfigRepository configs =
                mock(IdentityProviderConfigRepository.class);
        IdentityProviderConfigEntity entity =
                new IdentityProviderConfigEntity();
        entity.setTenantId("acme");
        entity.setVersion(7);
        entity.setStatus("ACTIVE");
        entity.setActiveJson("""
                {"mode":"oidc","preset":"keycloak",
                 "issuerUri":"https://idp.example.com/realms/acme",
                 "clientId":"acme-web",
                 "clientSecretRef":"secret://tenant-login-secret",
                 "redirectUri":"https://app.acme.example.com/cb",
                 "scopes":"openid profile","audience":"acme-api",
                 "groupsClaim":"groups",
                 "directoryType":"keycloak",
                 "directoryClientId":"acme-directory",
                 "directoryClientSecretRef":"secret://dir-secret"}
                """);
        when(configs.findByTenantId("acme"))
                .thenReturn(Optional.of(entity));
        IdentityProfileService service = new IdentityProfileService(
                properties, configs, provider(registry));
        Map<String, Object> profile = service.profile("acme");
        assertEquals(7L, profile.get("version"));
        assertEquals("db", profile.get("source"));
        String rendered = String.valueOf(profile);
        assertFalse(rendered.contains("tenant-login-secret"),
                rendered);
        assertFalse(rendered.contains("dir-secret"), rendered);
        assertFalse(rendered.contains("env-secret-value"),
                rendered);
        assertFalse(rendered.contains("secret://"), rendered);
        @SuppressWarnings("unchecked")
        Map<String, Object> login = (Map<String, Object>)
                profile.get("loginClient");
        assertEquals(Boolean.TRUE, login.get("secretConfigured"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> envs =
                (List<Map<String, Object>>)
                        profile.get("environments");
        assertEquals(1, envs.size());
        assertEquals(Boolean.TRUE, envs.get(0).get("loginByHost"));
        // Hash ổn định theo hình dạng profile.
        assertEquals(profile.get("contentHash"),
                service.profile("acme").get("contentHash"));
    }

    @Test
    void callbackHostMismatchBlockedBeforeTokenExchange() {
        ClusterSessionStore pending = new ClusterSessionStore();
        pending.putPending("state-1",
                new ClusterSessionStore.PendingRow("nonce",
                        "verifier", "/", Instant.now().plusSeconds(60),
                        "acme", "prod"));
        // Pending binding roundtrip giữ environment.
        ClusterSessionStore roundtrip = new ClusterSessionStore();
        roundtrip.putPending("state-2",
                new ClusterSessionStore.PendingRow("n", "v", "/",
                        Instant.now().plusSeconds(60), "acme",
                        "prod"));
        assertEquals("prod", roundtrip
                .consumePending("state-2", Instant.now())
                .orElseThrow().environmentKey());

        IdentityProperties properties = new IdentityProperties();
        OidcClientService client = new OidcClientService(
                properties, new IdentityClaimMapper(properties),
                mock(SecretResolver.class),
                (method, uri, headers, body) -> {
                    throw new AssertionError(
                            "token exchange must not run");
                },
                pending, null,
                IdentityStubEgress.guard("idp.example.com"));
        IdentityException error = assertThrows(
                IdentityException.class,
                () -> client.completeLogin("code", "state-1",
                        "dev"));
        assertEquals(403, error.getStatus());
    }
}
