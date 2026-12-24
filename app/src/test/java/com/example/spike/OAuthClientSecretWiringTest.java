package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.example.spike.eventregistry.application.DefinitionValidators;
import com.example.spike.eventregistry.application.EventSecretResolver;
import com.example.spike.eventregistry.application.WebhookAuthenticator;
import com.example.spike.eventregistry.domain.ChannelDefinition;
import com.example.spike.eventregistry.domain.ChannelTypes;
import com.example.spike.kernel.net.AddressScope;
import com.example.spike.secrets.api.OAuthClientAdmin;
import com.example.spike.secrets.api.SecretContext;
import com.example.spike.secrets.api.SecretLookup;
import com.example.spike.secrets.application.BoundSecretResolver;
import com.example.spike.secrets.application.OAuthClientStoreService;
import com.example.spike.secrets.application.OAuthTokenRevocationService;
import com.example.spike.secrets.application.TenantSecretCrypto;
import com.example.spike.secrets.application.TenantSecretStoreService;
import com.example.spike.serviceregistry.api.ServiceDefinition;
import com.example.spike.serviceregistry.api.ServiceRegistryException;
import com.example.spike.serviceregistry.application.DefinitionValidator;
import com.example.spike.serviceregistry.execution.AuthApplier;
import com.example.spike.serviceregistry.execution.OAuth2TokenProvider;
import com.example.spike.serviceregistry.execution.SsrfGuard;
import com.example.spike.serviceregistry.execution.UrlCodec;
import com.example.spike.serviceregistry.infrastructure.SecretResolverImpl;
import com.example.spike.web.api.EgressGuard;
import com.example.spike.web.api.HttpTransport;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;

/**
 * OAuth registry + bound-secret wiring pins (design
 * 2026-12-24 §3.4/§7 lát 1): a profile referencing a
 * registered client mints through the OPERATOR egress guard
 * with the secret resolved before the cache under an explicit
 * tenant/purpose/destination context; registry edit, secret
 * rotation and disable/delete invalidate the cached token;
 * scope/audience/mode ceilings fail before any token request;
 * BASIC keeps the secret out of the form; free-form
 * tenant-store references in designer definitions are rejected
 * at validation and fail closed at runtime; the Event matrix
 * allows inbound/HMAC and refuses outbound apiKey.
 */
class OAuthClientSecretWiringTest {

    private static final String KEY = Base64.getEncoder()
            .encodeToString(new byte[32]);
    private static final String TENANT = "acme";
    private static final String SECRET_V1 = "oauth-secret-v1";
    private static final String SECRET_V2 = "oauth-secret-v2";

    private TenantSecretStoreService tenantSecrets;
    private OAuthClientStoreService registry;
    private OAuthTokenRevocationService revocation;
    private JdbcTemplate jdbc;
    private SecretResolverImpl srSecrets;
    private EventSecretResolver eventSecrets;
    private AtomicInteger transportHits;
    private AtomicReference<String> lastBody;
    private AtomicReference<String> lastUrl;
    private AtomicReference<Map<String, String>> lastHeaders;
    private OAuth2TokenProvider provider;

    private static InetAddress ip(String literal) {
        try {
            return InetAddress.getByAddress(
                    AddressScope.parseLiteral(literal).orElseThrow());
        } catch (UnknownHostException e) {
            throw new IllegalStateException(e);
        }
    }

    private static EgressGuard guard() {
        Map<String, List<InetAddress>> dns = Map.of(
                "idp.example.com", List.of(ip("93.184.216.34")),
                "api.example.com", List.of(ip("93.184.216.34")));
        return new EgressGuard(host -> {
            List<InetAddress> answer = dns.get(host);
            if (answer == null) {
                throw new UnknownHostException(host);
            }
            return answer;
        }, List.of(), List.of(), true);
    }

    /** Legacy binding stub: only acme/SERVICE_AUTH/api host. */
    private static SecretLookup legacyBinding() {
        return new SecretLookup() {
            @Override
            public String resolveOrNull(SecretContext context,
                                        String secretRef) {
                boolean inScope = context.isTenantAuthored()
                        && TENANT.equals(context.tenantId())
                        && context.purpose()
                                == SecretContext.Purpose.SERVICE_AUTH
                        && context.destination() != null
                        && "api.example.com".equals(
                                context.destination().host());
                return inScope
                        && "secret://legacy-token".equals(secretRef)
                        ? "legacy-value" : null;
            }

            @Override
            public boolean isReference(String value) {
                return value != null
                        && value.startsWith("secret://");
            }
        };
    }

    private static OAuthClientAdmin.ClientDraft draft(
            String secretRef, String tokenUrl, String authMethod,
            String scope, String audience, List<String> modes,
            String status) {
        return new OAuthClientAdmin.ClientDraft("ERP", tokenUrl,
                null, "erp-client", secretRef, authMethod, scope,
                audience, modes, status);
    }

    @BeforeEach
    void setUp() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:oauth-wiring-"
                + System.nanoTime() + ";DB_CLOSE_DELAY=-1");
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("create table tenant_secret ("
                + "tenant_id varchar(255) not null, "
                + "name varchar(128) not null, "
                + "ciphertext text not null, "
                + "kid varchar(64) not null, "
                + "version bigint not null, "
                + "created_by varchar(255), "
                + "updated_by varchar(255), "
                + "created_at timestamp not null, "
                + "updated_at timestamp not null, "
                + "primary key (tenant_id, name))");
        jdbc.execute("create table oauth_client ("
                + "tenant_id varchar(255) not null, "
                + "client_key varchar(64) not null, "
                + "display_name varchar(255), "
                + "token_url varchar(2048) not null, "
                + "token_exchange_url varchar(2048), "
                + "client_id varchar(512) not null, "
                + "client_secret_ref varchar(512) not null, "
                + "auth_method varchar(32) not null, "
                + "scope varchar(1024), audience varchar(512), "
                + "allowed_propagation_modes varchar(128) "
                + "not null, status varchar(16) not null, "
                + "version bigint not null, "
                + "created_by varchar(255), "
                + "updated_by varchar(255), "
                + "created_at timestamp not null, "
                + "updated_at timestamp not null, "
                + "revocation_url varchar(2048), "
                + "registration_id varchar(64), "
                + "primary key (tenant_id, client_key))");
        jdbc.execute("create table oauth_minted_token ("
                + "tenant_id varchar(255) not null, "
                + "client_key varchar(64) not null, "
                + "registration_id varchar(64), "
                + "client_version bigint not null, "
                + "token_kind varchar(16) not null, "
                + "token_hash varchar(64) not null, "
                + "token_ciphertext text, "
                + "secret_fingerprint varchar(128), "
                + "revocation_url varchar(2048), "
                + "client_id varchar(512), "
                + "client_secret_ref varchar(512), "
                + "auth_method varchar(32), "
                + "status varchar(16) not null, "
                + "revocation_status varchar(16) not null, "
                + "revoke_reason varchar(32), "
                + "attempts int not null, "
                + "last_attempt_at timestamp, "
                + "expires_at timestamp not null, "
                + "created_at timestamp not null, "
                + "revoked_at timestamp, "
                + "primary key (tenant_id, client_key, "
                + "token_hash))");
        SecretLookup legacy = legacyBinding();
        tenantSecrets = new TenantSecretStoreService(jdbc,
                new TenantSecretCrypto(new MockEnvironment()
                        .withProperty(
                                "TENANT_SECRET_ENCRYPTION_KEY",
                                KEY), legacy), legacy);
        revocation = new OAuthTokenRevocationService(jdbc);
        registry = new OAuthClientStoreService(jdbc, revocation);
        BoundSecretResolver bound = new BoundSecretResolver(
                tenantSecrets, legacy);
        srSecrets = new SecretResolverImpl(new MockEnvironment(),
                legacy);
        eventSecrets = new EventSecretResolver(
                new MockEnvironment(), legacy, bound);
        transportHits = new AtomicInteger();
        lastBody = new AtomicReference<>();
        lastUrl = new AtomicReference<>();
        lastHeaders = new AtomicReference<>();
        HttpTransport transport = (method, url, headers, body) -> {
            transportHits.incrementAndGet();
            lastUrl.set(url);
            lastBody.set(body);
            lastHeaders.set(headers);
            return new HttpTransport.Response(200,
                    "{\"access_token\":\"tok-"
                            + transportHits.get()
                            + "\",\"expires_in\":3600}");
        };
        provider = new OAuth2TokenProvider(transport, bound,
                new UrlCodec(), null,
                new SsrfGuard(guard(), ""), registry, revocation);

        tenantSecrets.put(TENANT, "erp-oauth-secret", SECRET_V1,
                "op1");
        registry.put(TENANT, "erp-oauth",
                draft("secret://tenant/erp-oauth-secret",
                        "https://idp.example.com/oauth/token",
                        "CLIENT_SECRET_POST", "read write",
                        "https://api.example.com",
                        List.of("NONE", "TOKEN_EXCHANGE"),
                        "ACTIVE"),
                "op1", null);
    }

    private ServiceDefinition definition(String tenant) {
        return new ServiceDefinition("erpService", "ERP", "REST",
                tenant, 1, "https://api.example.com", null,
                List.of(), Map.of());
    }

    private ServiceDefinition.AuthProfile registryAuth(
            String scope, String audience, String mode) {
        return new ServiceDefinition.AuthProfile("OAUTH2", null,
                null, null, null, null, null, scope, mode,
                audience, null, "erp-oauth");
    }

    @Test
    void registryClientFetchesTokenAndCaches() {
        assertThat(provider.token(definition(TENANT),
                registryAuth("read", null, null)))
                .isEqualTo("tok-1");
        assertThat(lastUrl.get())
                .isEqualTo("https://idp.example.com/oauth/token");
        assertThat(lastBody.get())
                .contains("grant_type=client_credentials")
                .contains("client_id=erp-client")
                .contains("client_secret=" + SECRET_V1)
                .contains("scope=read")
                .contains("audience=https%3A%2F%2Fapi.example.com");
        assertThat(provider.token(definition(TENANT),
                registryAuth("read", null, null)))
                .isEqualTo("tok-1");
        assertThat(transportHits.get()).isEqualTo(1);
    }

    @Test
    void editSecretRotationDisableInvalidateCache() {
        assertThat(provider.token(definition(TENANT),
                registryAuth(null, null, null))).isEqualTo("tok-1");

        // Registry edit (version+1) mints again.
        registry.put(TENANT, "erp-oauth",
                draft("secret://tenant/erp-oauth-secret",
                        "https://idp.example.com/oauth/token",
                        "CLIENT_SECRET_POST", "read write",
                        "https://api.example.com",
                        List.of("NONE"), "ACTIVE"),
                "op2", 1L);
        assertThat(provider.token(definition(TENANT),
                registryAuth(null, null, null))).isEqualTo("tok-2");

        // Tenant-secret rotation alone mints again
        // (tenant:<version> fingerprint in the cache key).
        tenantSecrets.put(TENANT, "erp-oauth-secret", SECRET_V2,
                "op2");
        assertThat(provider.token(definition(TENANT),
                registryAuth(null, null, null))).isEqualTo("tok-3");
        assertThat(lastBody.get())
                .contains("client_secret=" + SECRET_V2);

        // Disable: cached token never served, no request sent.
        registry.put(TENANT, "erp-oauth",
                draft("secret://tenant/erp-oauth-secret",
                        "https://idp.example.com/oauth/token",
                        "CLIENT_SECRET_POST", "read write",
                        "https://api.example.com",
                        List.of("NONE"), "DISABLED"),
                "op2", 2L);
        assertThatThrownBy(() -> provider.token(
                definition(TENANT), registryAuth(null, null, null)))
                .isInstanceOf(ServiceRegistryException.class)
                .extracting(e -> ((ServiceRegistryException) e)
                        .getErrorCode())
                .isEqualTo("OAUTH2_TOKEN_FAILED");
        assertThat(transportHits.get()).isEqualTo(3);
    }

    @Test
    void concurrentCallsMintOnce() throws Exception {
        AtomicInteger hits = new AtomicInteger();
        HttpTransport slow = (method, url, headers, body) -> {
            hits.incrementAndGet();
            try {
                Thread.sleep(150);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return new HttpTransport.Response(200,
                    "{\"access_token\":\"tok-shared\","
                            + "\"expires_in\":3600}");
        };
        BoundSecretResolver bound = new BoundSecretResolver(
                tenantSecrets, legacyBinding());
        OAuth2TokenProvider concurrent = new OAuth2TokenProvider(
                slow, bound, new UrlCodec(), null,
                new SsrfGuard(guard(), ""), registry, revocation);
        var pool = java.util.concurrent.Executors
                .newFixedThreadPool(8);
        try {
            var futures = new java.util.ArrayList<
                    java.util.concurrent.Future<String>>();
            for (int i = 0; i < 8; i++) {
                futures.add(pool.submit(() -> concurrent.token(
                        definition(TENANT),
                        registryAuth(null, null, null))));
            }
            for (var future : futures) {
                assertThat(future.get()).isEqualTo("tok-shared");
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(hits.get()).isEqualTo(1);
    }

    @Test
    void ceilingsFailBeforeAnyTokenRequest() {
        // Scope beyond the registered ceiling.
        assertThatThrownBy(() -> provider.token(
                definition(TENANT),
                registryAuth("read admin", null, null)))
                .isInstanceOf(ServiceRegistryException.class);
        // Audience different from the registered audience.
        assertThatThrownBy(() -> provider.token(
                definition(TENANT),
                registryAuth(null, "https://other.example.com",
                        null)))
                .isInstanceOf(ServiceRegistryException.class);
        // Propagation mode not allowed for this client.
        assertThatThrownBy(() -> provider.token(
                definition(TENANT),
                registryAuth(null, null, "ON_BEHALF_OF")))
                .isInstanceOf(ServiceRegistryException.class);
        // Cross-tenant key and missing key: same generic fail.
        assertThatThrownBy(() -> provider.token(
                definition("other"), registryAuth(null, null, null)))
                .isInstanceOf(ServiceRegistryException.class)
                .hasMessageContaining("OAuth2 token request failed");
        assertThat(transportHits.get()).isZero();
    }

    @Test
    void basicAuthMethodKeepsSecretOutOfForm() {
        registry.put(TENANT, "erp-oauth",
                draft("secret://tenant/erp-oauth-secret",
                        "https://idp.example.com/oauth/token",
                        "CLIENT_SECRET_BASIC", "read write",
                        "https://api.example.com",
                        List.of("NONE"), "ACTIVE"),
                "op2", 1L);
        assertThat(provider.token(definition(TENANT),
                registryAuth(null, null, null))).isEqualTo("tok-1");
        assertThat(lastBody.get()).doesNotContain(SECRET_V1)
                .doesNotContain("client_secret");
        String expected = "Basic " + Base64.getEncoder()
                .encodeToString(("erp-client:" + SECRET_V1)
                        .getBytes(java.nio.charset.StandardCharsets
                                .UTF_8));
        assertThat(lastHeaders.get())
                .containsEntry("Authorization", expected);
    }

    @Test
    void metadataEndpointBlockedBeforeSend() {
        // Registry save already refuses http; a private https
        // endpoint is refused by the OPERATOR egress guard
        // before secret resolution and send.
        registry.put(TENANT, "erp-oauth",
                draft("secret://tenant/erp-oauth-secret",
                        "https://169.254.169.254/token",
                        "CLIENT_SECRET_POST", null, null,
                        List.of("NONE"), "ACTIVE"),
                "op2", 1L);
        assertThatThrownBy(() -> provider.token(
                definition(TENANT), registryAuth(null, null, null)))
                .isInstanceOf(ServiceRegistryException.class)
                .extracting(e -> ((ServiceRegistryException) e)
                        .getErrorCode())
                .isEqualTo("SERVICE_HOST_NOT_ALLOWED");
        assertThat(transportHits.get()).isZero();
    }

    @Test
    void legacyInlineWorksButFreeFormTenantStoreFails() {
        // Legacy inline with an operator-binding reference.
        var legacyAuth = new ServiceDefinition.AuthProfile(
                "OAUTH2", null, null, null,
                "https://idp.example.com/oauth/token",
                "legacy-client", "secret://legacy-token", null);
        // Binding stub only allows SERVICE_AUTH/api host, so
        // this fails closed generically rather than minting.
        assertThatThrownBy(() -> provider.token(
                definition(TENANT), legacyAuth))
                .isInstanceOf(ServiceRegistryException.class)
                .extracting(e -> ((ServiceRegistryException) e)
                        .getErrorCode())
                .isEqualTo("SECRET_NOT_FOUND");

        // Free-form tenant-store inline reference: runtime
        // fail-closed even though the secret exists.
        var freeForm = new ServiceDefinition.AuthProfile(
                "OAUTH2", null, null, null,
                "https://idp.example.com/oauth/token",
                "legacy-client", "secret://tenant/erp-oauth-secret",
                null);
        assertThatThrownBy(() -> provider.token(
                definition(TENANT), freeForm))
                .isInstanceOf(ServiceRegistryException.class)
                .extracting(e -> ((ServiceRegistryException) e)
                        .getErrorCode())
                .isEqualTo("SECRET_NOT_FOUND");
        assertThat(transportHits.get()).isZero();

        // BASIC/BEARER free-form tenant store also fails;
        // legacy binding in exact scope still works.
        AuthApplier applier = new AuthApplier(srSecrets, provider);
        var bearerTenantStore = new ServiceDefinition("svc",
                "Svc", "REST", TENANT, 1,
                "https://api.example.com",
                new ServiceDefinition.AuthProfile("BEARER", null,
                        "secret://tenant/erp-oauth-secret", null,
                        null, null, null, null),
                List.of(), Map.of());
        assertThatThrownBy(() -> applier.apply(bearerTenantStore,
                new java.util.HashMap<>(),
                "https://api.example.com/orders"))
                .isInstanceOf(ServiceRegistryException.class);
        var bearerLegacy = new ServiceDefinition("svc", "Svc",
                "REST", TENANT, 1, "https://api.example.com",
                new ServiceDefinition.AuthProfile("BEARER", null,
                        "secret://legacy-token", null, null, null,
                        null, null),
                List.of(), Map.of());
        Map<String, String> headers = new java.util.HashMap<>();
        applier.apply(bearerLegacy, headers,
                "https://api.example.com/orders");
        assertThat(headers).containsEntry("Authorization",
                "Bearer legacy-value");
    }

    @Test
    void eventMatrixInboundHmacAllowedOutboundApiKeyRefused() {
        tenantSecrets.put(TENANT, "webhook-key", "hook-value",
                "op1");
        WebhookAuthenticator authenticator =
                new WebhookAuthenticator(eventSecrets);
        var inboundApiKey = channel(ChannelTypes.INBOUND,
                ChannelTypes.AUTH_API_KEY,
                "secret://tenant/webhook-key");
        assertThat(authenticator.authenticate(inboundApiKey,
                "hook-value", "{}").ok()).isTrue();
        assertThat(authenticator.authenticate(inboundApiKey,
                "wrong", "{}").ok()).isFalse();

        var outboundHmac = channel(ChannelTypes.OUTBOUND,
                ChannelTypes.AUTH_HMAC,
                "secret://tenant/webhook-key");
        String signature = authenticator.outboundAuthValue(
                outboundHmac, "{}", "https://api.example.com/hook");
        assertThat(signature).isEqualTo(
                WebhookAuthenticator.hmacHex("hook-value", "{}"));

        var outboundApiKey = channel(ChannelTypes.OUTBOUND,
                ChannelTypes.AUTH_API_KEY,
                "secret://tenant/webhook-key");
        assertThat(authenticator.outboundAuthValue(outboundApiKey,
                "{}", "https://api.example.com/hook")).isNull();

        // Validation mirrors runtime for all three cells.
        DefinitionValidators validators = new DefinitionValidators();
        assertThat(validators.validateChannel(inboundApiKey))
                .isEmpty();
        assertThat(validators.validateChannel(outboundHmac))
                .isEmpty();
        assertThat(validators.validateChannel(outboundApiKey))
                .isNotEmpty();
        // Options *SecretRef tenant store stays refused.
        var optionChannel = new ChannelDefinition("orders",
                "Orders", "", TENANT, null, ChannelTypes.OUTBOUND,
                ChannelTypes.REST, "orderPlaced", null, "json",
                "fixed", "orderPlaced", "fixed", TENANT, List.of(),
                ChannelTypes.AUTH_NONE, null, null,
                Map.of("url", "https://api.example.com/hook",
                        "credentialsSecretRef",
                        "secret://tenant/webhook-key"),
                null, null);
        assertThat(validators.validateChannel(optionChannel))
                .isNotEmpty();
    }

    private ChannelDefinition channel(String direction,
                                      String authMode,
                                      String authSecretRef) {
        return new ChannelDefinition("orders", "Orders", "",
                TENANT, null, direction, ChannelTypes.REST,
                "orderPlaced", null, "json", "fixed",
                "orderPlaced", "fixed", TENANT, List.of(),
                authMode, authSecretRef, "X-Signature",
                Map.of("url", "https://api.example.com/hook"),
                null, null);
    }

    @Test
    void validatorsRejectTwoSourcesAndFreeForm() {
        DefinitionValidator validator = new DefinitionValidator();
        var op = new ServiceDefinition.OperationDefinition(
                "search", "search", "GET", "/orders", Map.of(),
                null, List.of(), List.of(), List.of(), null, null,
                null);
        validator.validate(new ServiceDefinition("erpService",
                "ERP", "REST", TENANT, 1,
                "https://api.example.com",
                registryAuth(null, null, null), List.of(),
                Map.of("search", op)));

        var mixed = new ServiceDefinition("erpService", "ERP",
                "REST", TENANT, 1, "https://api.example.com",
                new ServiceDefinition.AuthProfile("OAUTH2", null,
                        null, null,
                        "https://idp.example.com/token",
                        "erp-client",
                        "secret://tenant/erp-oauth-secret", null,
                        null, null, null, "erp-oauth"),
                List.of(), Map.of("search", op));
        assertThatThrownBy(() -> validator.validate(mixed))
                .isInstanceOf(ServiceRegistryException.class);

        var freeForm = new ServiceDefinition("svc", "Svc",
                "REST", TENANT, 1, "https://api.example.com",
                new ServiceDefinition.AuthProfile("BEARER", null,
                        "secret://tenant/api-token", null, null,
                        null, null, null),
                List.of(), Map.of("search", op));
        assertThatThrownBy(() -> validator.validate(freeForm))
                .isInstanceOf(ServiceRegistryException.class)
                .hasMessageContaining("oauthClientKey");
    }

    @Test
    void disableDenylistsMintedTokenImmediately() {
        assertThat(provider.token(definition(TENANT),
                registryAuth(null, null, null))).isEqualTo("tok-1");
        assertThat(registry.isTokenRevoked(TENANT, "erp-oauth",
                "tok-1")).isFalse();
        registry.put(TENANT, "erp-oauth",
                draft("secret://tenant/erp-oauth-secret",
                        "https://idp.example.com/oauth/token",
                        "CLIENT_SECRET_POST", "read write",
                        "https://api.example.com",
                        List.of("NONE"), "DISABLED"),
                "op2", 1L);
        assertThat(registry.isTokenRevoked(TENANT, "erp-oauth",
                "tok-1")).isTrue();
        // No revocation endpoint registered in this fixture:
        // unsupported is reported, never faked as revoked.
        assertThat(registry.revocationSummary(TENANT, "erp-oauth"))
                .isEqualTo(new OAuthClientAdmin
                        .RevocationSummary(0, 0, 1));
        assertThatThrownBy(() -> provider.token(
                definition(TENANT), registryAuth(null, null, null)))
                .isInstanceOf(ServiceRegistryException.class);
        assertThat(transportHits.get()).isEqualTo(1);
    }

    @Test
    void denylistedCachedTokenIsEvictedAndReminted() {
        assertThat(provider.token(definition(TENANT),
                registryAuth(null, null, null))).isEqualTo("tok-1");
        jdbc.update("update oauth_minted_token set "
                + "status = 'REVOKED', "
                + "revocation_status = 'UNSUPPORTED'");
        // Cache hit must consult the denylist, not serve tok-1.
        assertThat(provider.token(definition(TENANT),
                registryAuth(null, null, null))).isEqualTo("tok-2");
        assertThat(transportHits.get()).isEqualTo(2);
    }

    @Test
    void mintRacingDisableIsDiscardedNotServedOrCached() {
        BoundSecretResolver bound = new BoundSecretResolver(
                tenantSecrets, legacyBinding());
        HttpTransport disabling = (method, url, headers, body) -> {
            registry.put(TENANT, "erp-oauth",
                    draft("secret://tenant/erp-oauth-secret",
                            "https://idp.example.com/oauth/token",
                            "CLIENT_SECRET_POST", "read write",
                            "https://api.example.com",
                            List.of("NONE"), "DISABLED"),
                    "op2", 1L);
            return new HttpTransport.Response(200,
                    "{\"access_token\":\"tok-raced\","
                            + "\"expires_in\":3600}");
        };
        OAuth2TokenProvider racing = new OAuth2TokenProvider(
                disabling, bound, new UrlCodec(), null,
                new SsrfGuard(guard(), ""), registry, revocation);
        assertThatThrownBy(() -> racing.token(definition(TENANT),
                registryAuth(null, null, null)))
                .isInstanceOf(ServiceRegistryException.class)
                .extracting(e -> ((ServiceRegistryException) e)
                        .getErrorCode())
                .isEqualTo("OAUTH2_TOKEN_FAILED");
        assertThat(registry.isTokenRevoked(TENANT, "erp-oauth",
                "tok-raced")).isTrue();
    }
}
