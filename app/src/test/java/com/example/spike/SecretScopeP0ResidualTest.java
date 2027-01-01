package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.example.spike.eventregistry.application.DefinitionValidators;
import com.example.spike.eventregistry.application.EventSecretResolver;
import com.example.spike.eventregistry.domain.ChannelDefinition;
import com.example.spike.secrets.api.SecretContext;
import com.example.spike.secrets.api.SecretRefs;
import com.example.spike.secrets.application.PlatformSecretResolver;
import com.example.spike.secrets.infrastructure.SecretHttpTransport;
import com.example.spike.secrets.infrastructure.SecretVaultProperties;
import com.example.spike.serviceregistry.api.ServiceDefinition;
import com.example.spike.serviceregistry.application.DefinitionValidator;
import com.example.spike.serviceregistry.execution.OAuth2TokenProvider;
import com.example.spike.serviceregistry.execution.SsrfGuard;
import com.example.spike.serviceregistry.execution.UrlCodec;
import com.example.spike.serviceregistry.infrastructure.SecretResolverImpl;
import com.example.spike.web.api.HttpTransport;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.mock.env.MockEnvironment;

/**
 * P0 residual secret-scope matrix: tenant/purpose/destination
 * binding, encoding/legacy/env/store bypasses, cache isolation,
 * OAuth2 token cache scope. Synthetic values only.
 */
class SecretScopeP0ResidualTest {

    private static final SecretContext.Destination API =
            SecretContext.Destination.fromUrl("https://api.example.com/x");

    private SecretVaultProperties.Binding binding(String ref,
                                                  String destinations) {
        var binding = new SecretVaultProperties.Binding();
        binding.setRef(ref);
        binding.setDestinations(destinations);
        return binding;
    }

    private SecretVaultProperties propsWith(
            Map<String, Map<String, Map<String, SecretVaultProperties.Binding>>> bindings) {
        var props = new SecretVaultProperties();
        props.setBindings(bindings);
        return props;
    }

    private PlatformSecretResolver enforced(MockEnvironment env,
                                            SecretVaultProperties props,
                                            SecretHttpTransport transport) {
        env.setActiveProfiles("prod");
        return new PlatformSecretResolver(env, props, transport);
    }

    private SecretHttpTransport vaultFake(AtomicInteger hits,
                                          Map<String, String> values) {
        return (method, url, headers, body) -> {
            hits.incrementAndGet();
            for (var entry : values.entrySet()) {
                if (url.contains(entry.getKey())) {
                    return new SecretHttpTransport.Response(200,
                            "{\"data\":{\"data\":{\"value\":\""
                                    + entry.getValue()
                                    + "\"},\"metadata\":{\"version\":1}}}");
                }
            }
            return new SecretHttpTransport.Response(404, "{}");
        };
    }

    private MockEnvironment vaultEnv() {
        var env = new MockEnvironment();
        env.setProperty("VAULT_TOKEN", "test-bootstrap");
        return env;
    }

    private SecretVaultProperties vaultProps(
            Map<String, Map<String, Map<String, SecretVaultProperties.Binding>>> bindings) {
        var props = propsWith(bindings);
        props.getVault().setEnabled(true);
        props.getVault().setAddress("https://vault.example.com");
        return props;
    }

    private SecretContext tenant(String tenant,
                                 SecretContext.Purpose purpose,
                                 SecretContext.Destination destination) {
        return SecretContext.tenant(tenant, purpose, destination);
    }

    @Test
    void bindingExactScopePassesEverythingElseFailsClosed() {
        var hits = new AtomicInteger();
        var props = vaultProps(Map.of("tenant-a", Map.of("service-auth",
                Map.of("payments", binding(
                        "secret://vault/tenants/tenant-a/payments",
                        "https://api.example.com:443")))));
        var resolver = enforced(vaultEnv(), props, vaultFake(hits,
                Map.of("tenants/tenant-a/payments", "marker-a")));
        var ok = tenant("tenant-a",
                SecretContext.Purpose.SERVICE_AUTH, API);
        assertThat(resolver.resolveOrNull(ok, "secret://payments"))
                .isEqualTo("marker-a");
        assertThat(hits.get()).isEqualTo(1);
        // Destination spelling variants of the same host still match.
        assertThat(resolver.resolveOrNull(tenant("tenant-a",
                SecretContext.Purpose.SERVICE_AUTH,
                SecretContext.Destination.fromUrl(
                        "https://API.example.com./other")),
                "secret://payments")).isEqualTo("marker-a");

        List<SecretContext> denied = List.of(
                tenant("tenant-b", SecretContext.Purpose.SERVICE_AUTH, API),
                tenant("tenant-a", SecretContext.Purpose.SERVICE_OAUTH2, API),
                tenant("tenant-a", SecretContext.Purpose.CHANNEL_OUTBOUND, API),
                tenant("tenant-a", SecretContext.Purpose.SERVICE_AUTH,
                        SecretContext.Destination.fromUrl(
                                "https://evil.example.com")),
                tenant("tenant-a", SecretContext.Purpose.SERVICE_AUTH,
                        SecretContext.Destination.fromUrl(
                                "http://api.example.com")),
                tenant("tenant-a", SecretContext.Purpose.SERVICE_AUTH,
                        SecretContext.Destination.fromUrl(
                                "https://api.example.com:8443")),
                tenant("tenant-a", SecretContext.Purpose.SERVICE_AUTH, null),
                tenant(null, SecretContext.Purpose.SERVICE_AUTH, API));
        for (SecretContext ctx : denied) {
            assertThat(resolver.resolveOrNull(ctx, "secret://payments"))
                    .as("denied %s", ctx).isNull();
        }
        // No store hit for any denied scope (cache hit above aside).
        assertThat(hits.get()).isEqualTo(1);
        // Unknown name and out-of-scope are indistinguishable.
        String unknown = null;
        String outOfScope = null;
        try {
            resolver.resolve(ok, "secret://no-such-name");
        } catch (RuntimeException e) {
            unknown = e.getMessage();
        }
        try {
            resolver.resolve(denied.get(0), "secret://payments");
        } catch (RuntimeException e) {
            outOfScope = e.getMessage();
        }
        assertThat(unknown).isNotNull().isEqualTo(outOfScope)
                .doesNotContain("payments").doesNotContain("marker");
    }

    @Test
    void tenantAuthoredBackendSpellingsAllFail() {
        var env = vaultEnv();
        env.setProperty("MY_API_KEY", "env-marker");
        env.setProperty("sr.secrets.legacy-name", "legacy-marker");
        env.setProperty("spike.secrets.env-allowlist",
                "SESSION_ENCRYPTION_KEY");
        env.setProperty("SESSION_ENCRYPTION_KEY", "session-marker");
        var resolver = enforced(env, vaultProps(Map.of()),
                vaultFake(new AtomicInteger(),
                        Map.of("anything", "store-marker")));
        var ctx = tenant("tenant-a",
                SecretContext.Purpose.SERVICE_AUTH, API);
        for (String ref : List.of(
                "secret://env/MY_API_KEY",
                "secret://env/SESSION_ENCRYPTION_KEY",
                "secret://env/SPRING_DATASOURCE_PASSWORD",
                "secret://vault/tenants/tenant-b/payments#password",
                "secret://aws/other-tenant#password",
                "secret://azure/other-tenant",
                "secret://legacy-name",
                "secret://a.b",
                "secret://a/b",
                "secret://env%2fMY_API_KEY",
                "secret://%65nv/MY_API_KEY",
                " secret://payments",
                "secret://payments ",
                "SECRET://payments",
                "secret://payments#field",
                "secret://../payments",
                "secret://vault//x",
                "payments")) {
            assertThat(resolver.resolveOrNull(ctx, ref))
                    .as("ref %s", ref).isNull();
        }
        // Operator allowlist still works for the platform purpose,
        // and only there.
        assertThat(resolver.resolveOrNull(
                SecretContext.platform(SecretContext.Purpose.PLATFORM),
                "secret://env/SESSION_ENCRYPTION_KEY"))
                .isEqualTo("session-marker");
    }

    @Test
    void inboundBindingHasNoDestinationOutboundRequiresOne() {
        var props = propsWith(Map.of("tenant-a", Map.of(
                "channel-inbound", Map.of("hook",
                        binding("secret://hook-value", "")))));
        var env = new MockEnvironment();
        env.setProperty("sr.secrets.hook-value", "hook-marker");
        var resolver = enforced(env, props,
                vaultFake(new AtomicInteger(), Map.of()));
        assertThat(resolver.resolveOrNull(tenant("tenant-a",
                SecretContext.Purpose.CHANNEL_INBOUND, null),
                "secret://hook")).isEqualTo("hook-marker");
        assertThat(resolver.resolveOrNull(tenant("tenant-a",
                SecretContext.Purpose.CHANNEL_INBOUND, API),
                "secret://hook")).isNull();
        assertThat(resolver.resolveOrNull(tenant("tenant-b",
                SecretContext.Purpose.CHANNEL_INBOUND, null),
                "secret://hook")).isNull();
    }

    @Test
    void startupValidationRejectsBadBindingsAndEnforceFalse() {
        var transport = vaultFake(new AtomicInteger(), Map.of());
        assertThatThrownBy(() -> enforced(new MockEnvironment(),
                propsWith(Map.of("t", Map.of("service-auth", Map.of("x",
                        binding("secret://env/AWS_SECRET_ACCESS_KEY",
                                "https://api.example.com"))))),
                transport)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("platform credential");
        assertThatThrownBy(() -> enforced(new MockEnvironment(),
                propsWith(Map.of("t", Map.of("service-auth", Map.of("x",
                        binding("secret://vault/a",
                                "https://*.example.com"))))),
                transport)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("exact");
        assertThatThrownBy(() -> enforced(new MockEnvironment(),
                propsWith(Map.of("t", Map.of("service-auth", Map.of("x",
                        binding("secret://vault/a",
                                "https://169.254.169.254"))))),
                transport)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("metadata");
        assertThatThrownBy(() -> enforced(new MockEnvironment(),
                propsWith(Map.of("t", Map.of("channel-inbound",
                        Map.of("x", binding("secret://vault/a",
                                "https://api.example.com"))))),
                transport)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("channel-inbound");
        assertThatThrownBy(() -> enforced(new MockEnvironment(),
                propsWith(Map.of("t", Map.of("nope-purpose",
                        Map.of("x", binding("secret://vault/a",
                                "https://api.example.com"))))),
                transport)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("purpose");
        var prod = new MockEnvironment();
        prod.setActiveProfiles("prod");
        prod.setProperty("spike.secrets.tenant-scope.enforce", "false");
        assertThatThrownBy(() -> new PlatformSecretResolver(prod,
                new SecretVaultProperties(), transport))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("enforce=false");
    }

    @Test
    void devFallbackLegacyButRegisteredBindingStillEnforced() {
        var env = new MockEnvironment();
        env.setActiveProfiles("dev"); // L60: dev is explicit
        env.setProperty("sr.secrets.legacy-name", "legacy-marker");
        var props = propsWith(Map.of("tenant-a", Map.of("service-auth",
                Map.of("payments", binding("secret://legacy-name",
                        "https://api.example.com")))));
        var resolver = new PlatformSecretResolver(env, props,
                vaultFake(new AtomicInteger(), Map.of()));
        assertThat(resolver.isTenantScopeEnforced()).isFalse();
        assertThat(resolver.resolveOrNull(tenant("tenant-a",
                SecretContext.Purpose.SERVICE_AUTH,
                SecretContext.Destination.fromUrl(
                        "https://other.example.com")),
                "secret://legacy-name")).isEqualTo("legacy-marker");
        assertThat(resolver.resolveOrNull(tenant("tenant-a",
                SecretContext.Purpose.SERVICE_AUTH,
                SecretContext.Destination.fromUrl(
                        "https://other.example.com")),
                "secret://payments")).isNull();
        assertThat(resolver.resolveOrNull(tenant("tenant-a",
                SecretContext.Purpose.SERVICE_AUTH, API),
                "secret://payments")).isEqualTo("legacy-marker");
    }

    @Test
    void cacheIsScopedAndRevocable() {
        var hits = new AtomicInteger();
        var values = new java.util.concurrent.ConcurrentHashMap<>(
                Map.of("tenants/a/pay", "value-a1",
                        "tenants/b/pay", "value-b1"));
        var props = vaultProps(Map.of(
                "tenant-a", Map.of("service-auth", Map.of("payments",
                        binding("secret://vault/tenants/a/pay",
                                "https://api.example.com"))),
                "tenant-b", Map.of("service-auth", Map.of("payments",
                        binding("secret://vault/tenants/b/pay",
                                "https://api.example.com")))));
        var resolver = enforced(vaultEnv(), props,
                vaultFake(hits, values));
        var a = tenant("tenant-a", SecretContext.Purpose.SERVICE_AUTH, API);
        var b = tenant("tenant-b", SecretContext.Purpose.SERVICE_AUTH, API);
        assertThat(resolver.resolveOrNull(a, "secret://payments"))
                .isEqualTo("value-a1");
        assertThat(resolver.resolveOrNull(b, "secret://payments"))
                .isEqualTo("value-b1");
        assertThat(hits.get()).isEqualTo(2);
        // Cached: rotation invisible until invalidate, then re-read.
        values.put("tenants/a/pay", "value-a2");
        assertThat(resolver.resolveOrNull(a, "secret://payments"))
                .isEqualTo("value-a1");
        resolver.invalidate(a, "secret://payments");
        assertThat(resolver.resolveOrNull(a, "secret://payments"))
                .isEqualTo("value-a2");
        // Scope check runs before cache: wrong destination denied
        // even though a value is cached for the right one.
        assertThat(resolver.resolveOrNull(tenant("tenant-a",
                SecretContext.Purpose.SERVICE_AUTH,
                SecretContext.Destination.fromUrl(
                        "https://evil.example.com")),
                "secret://payments")).isNull();
        resolver.invalidateAll();
        assertThat(resolver.resolveOrNull(b, "secret://payments"))
                .isEqualTo("value-b1");
    }

    @Test
    void bindingPropertySyntaxBinds() {
        var env = new MockEnvironment();
        env.setProperty(
                "spike.secrets.bindings.tenant-a.service-auth.payments.ref",
                "secret://vault/tenants/tenant-a/payments#apiKey");
        env.setProperty(
                "spike.secrets.bindings.tenant-a.service-auth.payments.destinations",
                "https://api.example.com:443");
        env.setProperty("spike.secrets.tenant-scope.enforce", "true");
        var bound = Binder.get(env)
                .bind("spike.secrets", SecretVaultProperties.class).get();
        assertThat(bound.getTenantScope().getEnforce()).isTrue();
        var binding = bound.getBindings().get("tenant-a")
                .get("service-auth").get("payments");
        assertThat(binding.getRef())
                .isEqualTo("secret://vault/tenants/tenant-a/payments#apiKey");
        assertThat(binding.getDestinations())
                .isEqualTo("https://api.example.com:443");
    }

    @Test
    void moduleResolversDoNotShadowTenantScope() {
        var env = new MockEnvironment();
        env.setProperty("sr.secrets.shared", "sr-legacy");
        env.setProperty("spike.eventregistry.secrets.shared",
                "event-legacy");
        env.setProperty("spike.eventregistry.secret-hashes.hook",
                "abc123");
        var platform = enforced(env, propsWith(Map.of()),
                vaultFake(new AtomicInteger(), Map.of()));
        var sr = new SecretResolverImpl(env, platform);
        var ctx = tenant("tenant-a",
                SecretContext.Purpose.SERVICE_AUTH, API);
        assertThatThrownBy(() -> sr.resolve(ctx, "secret://shared"))
                .hasMessageNotContaining("shared")
                .hasMessageNotContaining("sr-legacy");
        assertThat(sr.resolve(
                SecretContext.operator(SecretContext.Purpose.OPERATOR),
                "secret://shared")).isEqualTo("sr-legacy");

        var event = new EventSecretResolver(env, platform);
        assertThat(event.resolve(ctx, "secret://shared")).isNull();
        assertThat(event.resolveHash(tenant("tenant-a",
                SecretContext.Purpose.CHANNEL_INBOUND, null),
                "secret://hook")).isNull();
        assertThat(event.resolve(
                SecretContext.operator(SecretContext.Purpose.OPERATOR),
                "secret://shared")).isEqualTo("event-legacy");
    }

    @Test
    void validatorsRejectNonCanonicalTenantRefs() {
        var op = new ServiceDefinition.OperationDefinition("op", "execute",
                "GET", "/x", Map.of(), null, List.of(), List.of(),
                List.of(), null, null, null);
        var auth = new ServiceDefinition.AuthProfile("BEARER", null,
                "secret://vault/tenants/other/pay#password", null, null,
                null, null, null);
        var definition = new ServiceDefinition("svc", "Svc", "REST",
                "tenant-a", 1, "https://api.example.com", auth,
                List.of(), Map.of("op", op));
        assertThatThrownBy(
                () -> new DefinitionValidator().validate(definition))
                .hasMessageContaining("secret://<name>");
        var channel = new ChannelDefinition("ch", "Ch", null, "tenant-a",
                1, "outbound", "rest", "evt", null, null, null, null,
                null, null, List.of(), "apiKey",
                "secret://env/MY_API_KEY", "X-Api-Key",
                Map.of("url", "https://api.example.com"), null, null);
        assertThat(new DefinitionValidators().validateChannel(channel))
                .anyMatch(p -> p.description().contains("secret://<name>"));
        assertThat(SecretRefs.tenantName("secret://payments-1_ok"))
                .isEqualTo("payments-1_ok");
    }

    @Test
    void oauthTokenCacheKeyCoversEndpointSecretAndDestination() {
        var transportHits = new AtomicInteger();
        HttpTransport transport = (method, url, headers, body) -> {
            transportHits.incrementAndGet();
            return new HttpTransport.Response(200,
                    "{\"access_token\":\"tok-" + transportHits.get()
                            + "\",\"expires_in\":3600}");
        };
        var secretOk = new AtomicReference<>(true);
        var provider = new OAuth2TokenProvider(transport,
                (ctx, ref) -> {
                    if (!secretOk.get()) {
                        throw new IllegalStateException("revoked");
                    }
                    return "client-secret";
                },
                new UrlCodec(), null, new SsrfGuard(new com.example.spike.web.api.EgressGuard(
                        host -> java.util.List.of(
                                java.net.InetAddress.getByAddress(
                                        new byte[] {93, (byte) 184, (byte) 216, 34})),
                        List.of(), List.of(), true), ""));
        var definition = new ServiceDefinition("svc", "Svc", "REST",
                "tenant-a", 1, "https://api.example.com", null,
                List.of(), Map.of());
        var auth = new ServiceDefinition.AuthProfile("OAUTH2", null, null,
                null, "https://idp.example.com/token", "client-1",
                "secret://oauth-secret", "api.read");
        assertThat(provider.token(definition, auth,
                "https://api.example.com/x")).isEqualTo("tok-1");
        assertThat(provider.token(definition, auth,
                "https://api.example.com/x")).isEqualTo("tok-1");
        // Final destination change: no replay of the cached token.
        assertThat(provider.token(definition, auth,
                "https://other.example.com/x")).isEqualTo("tok-2");
        // Token endpoint change.
        var auth2 = new ServiceDefinition.AuthProfile("OAUTH2", null, null,
                null, "https://idp2.example.com/token", "client-1",
                "secret://oauth-secret", "api.read");
        assertThat(provider.token(definition, auth2,
                "https://api.example.com/x")).isEqualTo("tok-3");
        // Client secret ref change.
        var auth3 = new ServiceDefinition.AuthProfile("OAUTH2", null, null,
                null, "https://idp.example.com/token", "client-1",
                "secret://oauth-secret-2", "api.read");
        assertThat(provider.token(definition, auth3,
                "https://api.example.com/x")).isEqualTo("tok-4");
        // Scope check before cache: revoked secret stops cached use.
        secretOk.set(false);
        assertThatThrownBy(() -> provider.token(definition, auth,
                "https://api.example.com/x"))
                .isInstanceOf(IllegalStateException.class);
    }
}
