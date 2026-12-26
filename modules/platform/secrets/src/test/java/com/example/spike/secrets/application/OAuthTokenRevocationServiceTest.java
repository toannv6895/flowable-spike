package com.example.spike.secrets.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import com.example.spike.secrets.api.BoundSecretPort;
import com.example.spike.secrets.api.OAuthClientAdmin;
import com.example.spike.secrets.api.OAuthTokenRevocationPort;
import com.example.spike.secrets.infrastructure.SecretHttpTransport;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * RFC 7009 revocation pins: disable/rotate denylists minted
 * tokens immediately and calls the registered revocation
 * endpoint with the mint-time client identity; provider
 * failure stays pending (never reported revoked) and retries
 * through the sweeper; the token value exists at rest only
 * as an envelope and is cleared after provider confirmation;
 * secret rotation behind the same reference revokes tokens
 * minted under the old fingerprint.
 */
class OAuthTokenRevocationServiceTest {

    private static final String KEY = Base64.getEncoder()
            .encodeToString(new byte[32]);
    private static final String SECRET = "client-" + "secret-value-1";

    private JdbcTemplate jdbc;
    private OAuthClientStoreService registry;
    private OAuthTokenRevocationService revocation;
    private List<String> revokeBodies;
    private List<Map<String, String>> revokeHeaders;
    private List<String> revokeUrls;
    private AtomicInteger revokeStatus;

    @BeforeEach
    void setUp() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:oauth-revoke-"
                + System.nanoTime() + ";DB_CLOSE_DELAY=-1");
        jdbc = new JdbcTemplate(dataSource);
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
        jdbc.execute(OAuthClientSchemaInitializerForTest
                .MINTED_DDL);
        TenantSecretCrypto crypto = new TenantSecretCrypto(KEY);
        BoundSecretPort bound = (context, ref) -> {
            // Only the revocation destination resolves.
            if (context.destination() != null
                    && "idp.example.com".equals(
                            context.destination().host())
                    && "secret://tenant/erp-secret".equals(ref)) {
                return new BoundSecretPort.ResolvedSecret(
                        SECRET, "tenant:1");
            }
            throw new BoundSecretPort.SecretNotFoundException();
        };
        revokeBodies = new ArrayList<>();
        revokeHeaders = new ArrayList<>();
        revokeUrls = new ArrayList<>();
        revokeStatus = new AtomicInteger(200);
        SecretHttpTransport transport = (method, uri, headers,
                body) -> {
            revokeUrls.add(uri);
            revokeHeaders.add(headers);
            revokeBodies.add(body);
            return new SecretHttpTransport.Response(
                    revokeStatus.get(), "");
        };
        revocation = new OAuthTokenRevocationService(jdbc, crypto,
                bound, transport);
        registry = new OAuthClientStoreService(jdbc, revocation);
        registry.put("acme", "erp-oauth", draft("ACTIVE",
                "CLIENT_SECRET_POST"), "op1", null);
    }

    private static OAuthClientAdmin.ClientDraft draft(
            String status, String authMethod) {
        return new OAuthClientAdmin.ClientDraft("ERP",
                "https://idp.example.com/oauth/token", null,
                "erp-client", "secret://tenant/erp-secret",
                authMethod, null, null, null, status,
                "https://idp.example.com/oauth/revoke");
    }

    private boolean mint(String access, String refresh,
                         String fingerprint) {
        var config = registry.resolveClient("acme", "erp-oauth")
                .orElseThrow();
        return registry.recordMinted(
                new OAuthTokenRevocationPort.Minted("acme",
                        "erp-oauth", config.registrationId(),
                        config.version(), fingerprint, access,
                        refresh,
                        Instant.now().plusSeconds(3600),
                        config.revocationUrl(), config.clientId(),
                        config.clientSecretRef(),
                        config.authMethod()));
    }

    @Test
    void disableRevokesAccessAndRefreshAtProvider() {
        assertThat(mint("access-1", "refresh-1", "tenant:1"))
                .isTrue();
        // At rest: envelope only, never the token value.
        assertThat(jdbc.queryForList(
                "select token_ciphertext from oauth_minted_token",
                String.class)).allSatisfy(value -> assertThat(value)
                        .startsWith("enc:v2:")
                        .doesNotContain("access-1")
                        .doesNotContain("refresh-1"));

        registry.put("acme", "erp-oauth",
                draft("DISABLED", "CLIENT_SECRET_POST"), "op2", 1L);

        assertThat(registry.isTokenRevoked("acme", "erp-oauth",
                "access-1")).isTrue();
        assertThat(revokeUrls).hasSize(2)
                .allMatch("https://idp.example.com/oauth/revoke"
                        ::equals);
        assertThat(revokeBodies).anySatisfy(body -> assertThat(body)
                .contains("token=access-1")
                .contains("token_type_hint=access_token")
                .contains("client_id=erp-client")
                .contains("client_secret=" + SECRET));
        assertThat(revokeBodies).anySatisfy(body -> assertThat(body)
                .contains("token=refresh-1")
                .contains("token_type_hint=refresh_token"));
        assertThat(registry.revocationSummary("acme", "erp-oauth"))
                .isEqualTo(new OAuthClientAdmin
                        .RevocationSummary(0, 2, 0));
        // Envelope cleared once the provider confirmed.
        assertThat(jdbc.queryForObject(
                "select count(*) from oauth_minted_token "
                        + "where token_ciphertext is not null",
                Long.class)).isZero();
    }

    @Test
    void providerFailureStaysPendingThenSweeperRetries() {
        assertThat(mint("access-2", null, "tenant:1")).isTrue();
        revokeStatus.set(500);
        registry.put("acme", "erp-oauth",
                draft("DISABLED", "CLIENT_SECRET_POST"), "op2", 1L);
        // Local denylist is immediate; provider outcome is
        // pending, not claimed revoked.
        assertThat(registry.isTokenRevoked("acme", "erp-oauth",
                "access-2")).isTrue();
        assertThat(registry.revocationSummary("acme", "erp-oauth"))
                .isEqualTo(new OAuthClientAdmin
                        .RevocationSummary(1, 0, 0));

        revokeStatus.set(200);
        // Backdate the attempt so the sweeper backoff passes.
        jdbc.update("update oauth_minted_token set "
                + "last_attempt_at = timestampadd(minute, -5, "
                + "current_timestamp)");
        revocation.sweep();
        assertThat(registry.revocationSummary("acme", "erp-oauth"))
                .isEqualTo(new OAuthClientAdmin
                        .RevocationSummary(0, 1, 0));
    }

    @Test
    void basicAuthKeepsSecretOutOfForm() {
        registry.put("acme", "erp-oauth",
                draft("ACTIVE", "CLIENT_SECRET_BASIC"), "op2", 1L);
        assertThat(mint("access-3", null, "tenant:1")).isTrue();
        registry.put("acme", "erp-oauth",
                draft("DISABLED", "CLIENT_SECRET_BASIC"), "op2", 2L);
        assertThat(revokeBodies).hasSize(1);
        assertThat(revokeBodies.get(0))
                .contains("token=access-3")
                .doesNotContain(SECRET)
                .doesNotContain("client_secret");
        assertThat(revokeHeaders.get(0).get("Authorization"))
                .startsWith("Basic ");
        String decoded = new String(Base64.getDecoder().decode(
                revokeHeaders.get(0).get("Authorization")
                        .substring("Basic ".length())));
        assertThat(decoded).isEqualTo("erp-client:" + SECRET);
    }

    @Test
    void secretRotationBehindSameRefRevokesOldFingerprint() {
        assertThat(mint("access-old", null, "tenant:1")).isTrue();
        assertThat(mint("access-new", null, "tenant:2")).isTrue();
        assertThat(registry.isTokenRevoked("acme", "erp-oauth",
                "access-old")).isTrue();
        assertThat(registry.isTokenRevoked("acme", "erp-oauth",
                "access-new")).isFalse();
        assertThat(revokeBodies).hasSize(1);
        assertThat(revokeBodies.get(0)).contains("token=access-old");
    }

    @Test
    void deleteAfterDisableKeepsDenylistAcrossRecreate() {
        assertThat(mint("access-4", null, "tenant:1")).isTrue();
        registry.put("acme", "erp-oauth",
                draft("DISABLED", "CLIENT_SECRET_POST"), "op2", 1L);
        registry.delete("acme", "erp-oauth");
        registry.put("acme", "erp-oauth",
                draft("ACTIVE", "CLIENT_SECRET_POST"), "op3", null);
        assertThat(registry.isTokenRevoked("acme", "erp-oauth",
                "access-4")).isTrue();
        assertThat(mint("access-5", null, "tenant:1")).isTrue();
    }
}
