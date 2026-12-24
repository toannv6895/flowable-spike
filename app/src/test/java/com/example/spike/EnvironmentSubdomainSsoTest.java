package com.example.spike;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.identity.domain.IdentityException;
import com.example.spike.identity.environment.DeploymentEnvironmentEntity;
import com.example.spike.identity.environment.DeploymentEnvironmentRepository;
import com.example.spike.identity.environment.EnvironmentAccessFilter;
import com.example.spike.identity.environment.EnvironmentHostFilter;
import com.example.spike.identity.environment.EnvironmentProperties;
import com.example.spike.identity.environment.EnvironmentRegistryService;
import com.example.spike.identity.environment.EnvironmentSettings;
import com.example.spike.kernel.http.ApiHeaders;
import com.example.spike.secrets.api.TenantSecrets;
import com.example.spike.web.api.HttpTransport;
import jakarta.servlet.FilterChain;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * Deployment-environment subdomain + SSO slice: registry
 * dev/test/prod, host resolution fail-closed, cross-environment
 * token binding, cross-tenant rejection, per-environment
 * permissions and role mapping, write-only client secret, OIDC
 * discovery test connection.
 */
class EnvironmentSubdomainSsoTest {

    private final Map<String, DeploymentEnvironmentEntity> rows =
            new LinkedHashMap<>();
    private final Map<String, String> secrets = new LinkedHashMap<>();
    private final AtomicBoolean secretsEnabled =
            new AtomicBoolean(true);
    private final AtomicReference<String> discoveryBody =
            new AtomicReference<>();
    private EnvironmentRegistryService registry;
    private EnvironmentProperties properties;

    @BeforeEach
    void setUp() {
        DeploymentEnvironmentRepository repository =
                mock(DeploymentEnvironmentRepository.class);
        when(repository.findAll()).thenAnswer(inv ->
                new ArrayList<>(rows.values()));
        when(repository.findById(any())).thenAnswer(inv -> {
            DeploymentEnvironmentEntity.Key key = inv.getArgument(0);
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
            rows.put(row.getTenantId() + "/" + row.getEnvKey(), row);
            return row;
        });
        org.mockito.Mockito.doAnswer(inv -> {
            DeploymentEnvironmentEntity row = inv.getArgument(0);
            rows.remove(row.getTenantId() + "/" + row.getEnvKey());
            return null;
        }).when(repository).delete(any());

        TenantSecrets tenantSecrets = mock(TenantSecrets.class);
        when(tenantSecrets.enabled())
                .thenAnswer(inv -> secretsEnabled.get());
        when(tenantSecrets.put(any(), any(), any(), any()))
                .thenAnswer(inv -> {
                    secrets.put(inv.getArgument(0) + "/"
                            + inv.getArgument(1),
                            inv.getArgument(2));
                    return new TenantSecrets.Metadata(
                            inv.getArgument(1), 1, "test", "test",
                            null, null);
                });
        org.mockito.Mockito.doAnswer(inv -> {
            secrets.remove(inv.getArgument(0) + "/"
                    + inv.getArgument(1));
            return null;
        }).when(tenantSecrets).delete(any(), any());

        HttpTransport transport = (method, url, headers, body) ->
                new HttpTransport.Response(200,
                        discoveryBody.get());
        properties = new EnvironmentProperties();
        registry = new EnvironmentRegistryService(repository,
                properties, provider(tenantSecrets),
                provider(mock(AuditTrail.class)),
                IdentityStubEgress.guard("idp.example.com",
                        "idp-test.example.com"),
                transport);
        registry.reload();
    }

    private static <T> ObjectProvider<T> provider(T value) {
        @SuppressWarnings("unchecked")
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(value);
        return provider;
    }

    private EnvironmentSettings settings(String envKey,
            String issuer) {
        return new EnvironmentSettings(envKey, null,
                "example.com", "prod".equals(envKey), true,
                issuer, "client-" + envKey, null, false,
                "https://" + envKey
                        + ".example.com/api/identity/callback",
                "openid profile", "api-" + envKey,
                Map.of("idp-approvers", List.of("approvers")),
                List.of(), List.of(), null);
    }

    private void registerThree() {
        registry.save("default", "dev",
                settings("dev", "https://idp.example.com/realms/dev"),
                "admin", Set.of("admin"));
        registry.save("default", "test",
                settings("test",
                        "https://idp-test.example.com/realms/test"),
                "admin", Set.of("admin"));
        registry.save("default", "prod",
                settings("prod", "https://idp.example.com/realms/prod"),
                "admin", Set.of("admin"));
    }

    @Test
    void registryResolvesDevTestProdHostsAndBanner() {
        assertFalse(registry.routingActive());
        registerThree();
        assertTrue(registry.routingActive());
        assertEquals("dev", registry.resolveHost(
                "dev.example.com:8443").orElseThrow().envKey());
        assertEquals("test", registry.resolveHost(
                "TEST.example.com.").orElseThrow().envKey());
        var prod = registry.resolveHost("prod.example.com")
                .orElseThrow();
        assertTrue(prod.production());
        Map<String, Object> banner =
                registry.banner(Optional.of(prod));
        assertEquals(Boolean.TRUE, banner.get("resolved"));
        assertEquals(Boolean.TRUE, banner.get("production"));
        assertTrue(registry.resolveHost("evil.example.com")
                .isEmpty());
        assertTrue(registry.resolveHost("example.com").isEmpty());
        assertTrue(registry.resolveHost(
                "a.dev.example.com").isEmpty());
    }

    @Test
    void unknownHostFailsClosedAndKnownHostPasses()
            throws Exception {
        registerThree();
        EnvironmentHostFilter filter = new EnvironmentHostFilter(
                registry, new MockEnvironment());
        MockHttpServletRequest unknown =
                new MockHttpServletRequest("GET", "/api/work/tasks");
        unknown.addHeader("Host", "evil.example.com");
        MockHttpServletResponse unknownResponse =
                new MockHttpServletResponse();
        AtomicBoolean chained = new AtomicBoolean();
        filter.doFilter(unknown, unknownResponse,
                (req, res) -> chained.set(true));
        assertFalse(chained.get());
        assertEquals(403, unknownResponse.getStatus());
        assertTrue(unknownResponse.getContentAsString()
                .contains("IDENTITY_ENV_HOST_UNKNOWN"));

        MockHttpServletRequest known =
                new MockHttpServletRequest("GET", "/api/work/tasks");
        known.addHeader("Host", "test.example.com");
        MockHttpServletResponse knownResponse =
                new MockHttpServletResponse();
        filter.doFilter(known, knownResponse,
                (req, res) -> chained.set(true));
        assertTrue(chained.get());
        assertEquals("test", ((EnvironmentRegistryService.Snapshot)
                known.getAttribute(
                        EnvironmentRegistryService
                                .REQUEST_ATTRIBUTE)).envKey());
    }

    @Test
    void loopbackBypassesOnlyUnderDevProfile() throws Exception {
        registerThree();
        MockHttpServletRequest request =
                new MockHttpServletRequest("GET", "/api/work/tasks");
        request.addHeader("Host", "localhost:5173");
        AtomicBoolean chained = new AtomicBoolean();
        FilterChain chain = (req, res) -> chained.set(true);

        new EnvironmentHostFilter(registry,
                new MockEnvironment().withProperty(
                        "spring.profiles.active", "dev"))
                .doFilter(request, new MockHttpServletResponse(),
                        chain);
        // MockEnvironment profile activation via setActiveProfiles
        // is the reliable seam; assert both directions with it.
        MockEnvironment dev = new MockEnvironment();
        dev.setActiveProfiles("dev");
        chained.set(false);
        new EnvironmentHostFilter(registry, dev).doFilter(
                request, new MockHttpServletResponse(), chain);
        assertTrue(chained.get());

        MockEnvironment prod = new MockEnvironment();
        prod.setActiveProfiles("prod");
        chained.set(false);
        MockHttpServletResponse response =
                new MockHttpServletResponse();
        new EnvironmentHostFilter(registry, prod).doFilter(
                request, response, chain);
        assertFalse(chained.get());
        assertEquals(403, response.getStatus());
    }

    private static String token(String issuer, String audience) {
        String header = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"alg\":\"RS256\"}"
                        .getBytes(StandardCharsets.UTF_8));
        String payload = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(("{\"iss\":\"" + issuer
                        + "\",\"aud\":\"" + audience + "\"}")
                        .getBytes(StandardCharsets.UTF_8));
        return header + "." + payload + ".signature";
    }

    @Test
    void crossEnvironmentTokenIsRejected() throws Exception {
        registerThree();
        EnvironmentHostFilter filter = new EnvironmentHostFilter(
                registry, new MockEnvironment());
        // Token issued by the test IdP presented on the prod host.
        MockHttpServletRequest cross =
                new MockHttpServletRequest("GET", "/api/work/tasks");
        cross.addHeader("Host", "prod.example.com");
        cross.addHeader("Authorization", "Bearer " + token(
                "https://idp-test.example.com/realms/test",
                "api-test"));
        MockHttpServletResponse crossResponse =
                new MockHttpServletResponse();
        AtomicBoolean chained = new AtomicBoolean();
        filter.doFilter(cross, crossResponse,
                (req, res) -> chained.set(true));
        assertFalse(chained.get());
        assertEquals(401, crossResponse.getStatus());
        assertTrue(crossResponse.getContentAsString()
                .contains("IDENTITY_ENV_TOKEN_MISMATCH"));

        // Right issuer, wrong audience for this environment.
        MockHttpServletRequest wrongAudience =
                new MockHttpServletRequest("GET", "/api/work/tasks");
        wrongAudience.addHeader("Host", "prod.example.com");
        wrongAudience.addHeader("Authorization", "Bearer " + token(
                "https://idp.example.com/realms/prod", "api-dev"));
        MockHttpServletResponse wrongResponse =
                new MockHttpServletResponse();
        filter.doFilter(wrongAudience, wrongResponse,
                (req, res) -> chained.set(true));
        assertFalse(chained.get());
        assertEquals(401, wrongResponse.getStatus());

        // Correct issuer + audience passes the binding check.
        MockHttpServletRequest ok =
                new MockHttpServletRequest("GET", "/api/work/tasks");
        ok.addHeader("Host", "prod.example.com");
        ok.addHeader("Authorization", "Bearer " + token(
                "https://idp.example.com/realms/prod", "api-prod"));
        filter.doFilter(ok, new MockHttpServletResponse(),
                (req, res) -> chained.set(true));
        assertTrue(chained.get());
    }

    @Test
    void crossTenantAndAccessGroupsAndRoleMapping()
            throws Exception {
        EnvironmentSettings prod = new EnvironmentSettings(
                "prod", null, "example.com", true, true,
                "https://idp.example.com/realms/prod", "client-prod",
                null, false,
                "https://prod.example.com/api/identity/callback",
                "openid", "api-prod",
                Map.of("idp-approvers", List.of("approvers")),
                List.of("approvers"), List.of(), null);
        registry.save("default", "prod", prod, "admin",
                Set.of("admin"));
        var snapshot = registry.resolveHost("prod.example.com")
                .orElseThrow();
        EnvironmentAccessFilter filter =
                new EnvironmentAccessFilter();

        // Cross-tenant caller on this tenant's subdomain.
        MockHttpServletRequest crossTenant =
                new MockHttpServletRequest("GET", "/api/work/tasks");
        crossTenant.setAttribute(
                EnvironmentRegistryService.REQUEST_ATTRIBUTE,
                snapshot);
        crossTenant.addHeader(ApiHeaders.TENANT, "other");
        crossTenant.addHeader(ApiHeaders.GROUPS, "approvers");
        MockHttpServletResponse crossResponse =
                new MockHttpServletResponse();
        AtomicBoolean chained = new AtomicBoolean();
        filter.doFilter(crossTenant, crossResponse,
                (req, res) -> chained.set(true));
        assertFalse(chained.get());
        assertEquals(403, crossResponse.getStatus());
        assertTrue(crossResponse.getContentAsString()
                .contains("IDENTITY_ENV_TENANT_MISMATCH"));

        // Same tenant but no access group (before mapping).
        MockHttpServletRequest denied =
                new MockHttpServletRequest("GET", "/api/work/tasks");
        denied.setAttribute(
                EnvironmentRegistryService.REQUEST_ATTRIBUTE,
                snapshot);
        denied.addHeader(ApiHeaders.TENANT, "default");
        denied.addHeader(ApiHeaders.GROUPS, "viewers");
        MockHttpServletResponse deniedResponse =
                new MockHttpServletResponse();
        filter.doFilter(denied, deniedResponse,
                (req, res) -> chained.set(true));
        assertFalse(chained.get());
        assertTrue(deniedResponse.getContentAsString()
                .contains("IDENTITY_ENV_ACCESS_DENIED"));

        // IdP group maps to the access group in this environment.
        MockHttpServletRequest mapped =
                new MockHttpServletRequest("GET", "/api/work/tasks");
        mapped.setAttribute(
                EnvironmentRegistryService.REQUEST_ATTRIBUTE,
                snapshot);
        mapped.addHeader(ApiHeaders.TENANT, "default");
        mapped.addHeader(ApiHeaders.GROUPS, "idp-approvers");
        AtomicReference<String> downstreamGroups =
                new AtomicReference<>();
        filter.doFilter(mapped, new MockHttpServletResponse(),
                (req, res) -> downstreamGroups.set(
                        ((jakarta.servlet.http.HttpServletRequest)
                                req).getHeader(ApiHeaders.GROUPS)));
        assertTrue(downstreamGroups.get().contains("approvers"));
        assertTrue(downstreamGroups.get()
                .contains("idp-approvers"));
    }

    @Test
    void clientSecretIsWriteOnly() {
        EnvironmentSettings withSecret = new EnvironmentSettings(
                "prod", null, "example.com", true, true,
                "https://idp.example.com/realms/prod", "client-prod",
                "write-only-fixture-value", false,
                "https://prod.example.com/api/identity/callback",
                "openid", "api-prod", Map.of(), List.of(),
                List.of(), null);
        Map<String, Object> view = registry.save("default", "prod",
                withSecret, "admin", Set.of("admin"));
        assertEquals(Boolean.TRUE,
                view.get("clientSecretConfigured"));
        assertFalse(view.toString().contains("write-only-fixture-value"));
        assertFalse(view.toString().contains("secret://"));
        assertEquals("write-only-fixture-value", secrets.get(
                "default/env-prod-oidc-client-secret"));
        assertFalse(registry.list("default").toString()
                .contains("write-only-fixture-value"));

        // Secret store disabled: refuse, never store plain.
        secretsEnabled.set(false);
        IdentityException failure = assertThrows(
                IdentityException.class, () -> registry.save(
                        "default", "dev",
                        new EnvironmentSettings("dev", null,
                                "example.com", false, true,
                                "https://idp.example.com/realms/dev",
                                "client-dev", "plain", false,
                                "https://dev.example.com/cb",
                                "openid", null, Map.of(), List.of(),
                                List.of(), null),
                        "admin", Set.of("admin")));
        assertEquals(400, failure.getStatus());
    }

    @Test
    void validationAndHostConflictAndEnvAdminNarrowing() {
        registerThree();
        // Redirect URI on another environment's host.
        assertThrows(IdentityException.class, () -> registry.save(
                "default", "dev",
                new EnvironmentSettings("dev", null, "example.com",
                        false, true,
                        "https://idp.example.com/realms/dev",
                        "client-dev", null, false,
                        "https://prod.example.com/cb", "openid",
                        null, Map.of(), List.of(), List.of(), null),
                "admin", Set.of("admin")));
        // Scopes without openid.
        assertThrows(IdentityException.class, () -> registry.save(
                "default", "dev",
                new EnvironmentSettings("dev", null, "example.com",
                        false, true,
                        "https://idp.example.com/realms/dev",
                        "client-dev", null, false,
                        "https://dev.example.com/cb", "profile",
                        null, Map.of(), List.of(), List.of(), null),
                "admin", Set.of("admin")));
        // Plain-http issuer outside loopback.
        assertThrows(IdentityException.class, () -> registry.save(
                "default", "dev",
                new EnvironmentSettings("dev", null, "example.com",
                        false, true, "http://idp.example.com/dev",
                        "client-dev", null, false,
                        "https://dev.example.com/cb", "openid",
                        null, Map.of(), List.of(), List.of(), null),
                "admin", Set.of("admin")));
        // Another tenant cannot claim the same host.
        IdentityException conflict = assertThrows(
                IdentityException.class, () -> registry.save(
                        "other", "prod",
                        settings("prod",
                                "https://idp.example.com/realms/x"),
                        "admin", Set.of("admin")));
        assertEquals(409, conflict.getStatus());

        // adminGroups narrows: identity admin alone is not enough
        // to change or delete this environment afterwards.
        registry.save("default", "prod",
                new EnvironmentSettings("prod", null, "example.com",
                        true, true,
                        "https://idp.example.com/realms/prod",
                        "client-prod", null, false,
                        "https://prod.example.com/cb", "openid",
                        "api-prod", Map.of(), List.of(),
                        List.of("prod-admins"), null),
                "admin", Set.of("admin"));
        IdentityException denied = assertThrows(
                IdentityException.class, () -> registry.delete(
                        "default", "prod", "admin",
                        Set.of("admin")));
        assertEquals(403, denied.getStatus());
        registry.delete("default", "prod", "admin",
                Set.of("admin", "prod-admins"));
        assertTrue(registry.resolveHost("prod.example.com")
                .isEmpty());
    }

    @Test
    void testConnectionValidatesDiscoveryIssuer() {
        registerThree();
        discoveryBody.set("{"
                + "\"issuer\":\"https://idp.example.com/realms/prod\","
                + "\"authorization_endpoint\":"
                + "\"https://idp.example.com/auth\","
                + "\"token_endpoint\":"
                + "\"https://idp.example.com/token\","
                + "\"jwks_uri\":\"https://idp.example.com/jwks\"}");
        Map<String, Object> ok = registry.testConnection(
                "default", "prod", "admin", Set.of("admin"));
        assertEquals(Boolean.TRUE, ok.get("ok"));

        // Discovery document of another environment's realm.
        discoveryBody.set("{"
                + "\"issuer\":\"https://idp.example.com/realms/dev\","
                + "\"authorization_endpoint\":"
                + "\"https://idp.example.com/auth\","
                + "\"token_endpoint\":"
                + "\"https://idp.example.com/token\","
                + "\"jwks_uri\":\"https://idp.example.com/jwks\"}");
        Map<String, Object> mismatch = registry.testConnection(
                "default", "prod", "admin", Set.of("admin"));
        assertEquals(Boolean.FALSE, mismatch.get("ok"));
        assertTrue(String.valueOf(mismatch.get("detail"))
                .contains("does not match"));
    }

    @Test
    void disabledEnvironmentRejectsAndRoutingOffBypasses()
            throws Exception {
        registry.save("default", "test",
                new EnvironmentSettings("test", null, "example.com",
                        false, false, null, null, null, false, null,
                        null, null, Map.of(), List.of(), List.of(),
                        null),
                "admin", Set.of("admin"));
        registerThree();
        registry.save("default", "test",
                new EnvironmentSettings("test", null, "example.com",
                        false, false,
                        "https://idp-test.example.com/realms/test",
                        "client-test", null, false,
                        "https://test.example.com/cb", "openid",
                        "api-test", Map.of(), List.of(), List.of(),
                        null),
                "admin", Set.of("admin"));
        EnvironmentHostFilter filter = new EnvironmentHostFilter(
                registry, new MockEnvironment());
        MockHttpServletRequest request =
                new MockHttpServletRequest("GET", "/api/work/tasks");
        request.addHeader("Host", "test.example.com");
        MockHttpServletResponse response =
                new MockHttpServletResponse();
        AtomicBoolean chained = new AtomicBoolean();
        filter.doFilter(request, response,
                (req, res) -> chained.set(true));
        assertFalse(chained.get());
        assertTrue(response.getContentAsString()
                .contains("IDENTITY_ENV_DISABLED"));

        properties.setHostRouting(
                EnvironmentProperties.ROUTING_OFF);
        filter.doFilter(request, new MockHttpServletResponse(),
                (req, res) -> chained.set(true));
        assertTrue(chained.get());
    }
}
