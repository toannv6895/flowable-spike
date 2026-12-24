package com.example.spike.secrets.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import com.example.spike.secrets.api.OAuthClientAdmin;
import com.example.spike.secrets.api.OAuthTokenRevocationPort;
import com.example.spike.secrets.api.OAuthClientAdmin.OAuthClientException;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * OAuth client registry pins (design 2026-12-24 §3):
 * tenant-scoped CRUD with optimistic version, two-step delete
 * (ACTIVE refused), runtime resolution only for ACTIVE
 * clients of the exact tenant, and the hard rule that the
 * client secret is only ever a reference — plain values and
 * store paths are rejected and nothing is stored.
 */
class OAuthClientStoreServiceTest {

    private static final OAuthClientAdmin.ClientDraft ERP =
            new OAuthClientAdmin.ClientDraft("ERP",
                    "https://idp.example.com/oauth/token", null,
                    "erp-client", "secret://tenant/erp-secret",
                    "CLIENT_SECRET_POST", "read write",
                    "https://api.example.com",
                    List.of("NONE", "TOKEN_EXCHANGE"), "ACTIVE");

    private JdbcTemplate jdbc;
    private OAuthClientStoreService registry;

    @BeforeEach
    void setUp() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:oauth-client-"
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
        registry = new OAuthClientStoreService(jdbc);
    }

    private static OAuthClientAdmin.ClientDraft draft(
            String secretRef, String tokenUrl, String status) {
        return new OAuthClientAdmin.ClientDraft("ERP", tokenUrl,
                null, "erp-client", secretRef,
                "CLIENT_SECRET_POST", null, null, null, status);
    }

    @Test
    void createUpdateOptimisticVersionAndRuntimeResolve() {
        OAuthClientAdmin.Client created = registry.put(
                "acme", "erp-oauth", ERP, "op1", null);
        assertThat(created.version()).isEqualTo(1);
        assertThat(registry.resolveClient("acme", "erp-oauth"))
                .isPresent()
                .get().extracting(c -> c.clientSecretRef())
                .isEqualTo("secret://tenant/erp-secret");

        // Create-only over an existing key conflicts.
        assertThatThrownBy(() -> registry.put(
                "acme", "erp-oauth", ERP, "op1", null))
                .isInstanceOf(OAuthClientException.class)
                .extracting(e -> ((OAuthClientException) e).kind())
                .isEqualTo(OAuthClientException.Kind.CONFLICT);
        // Stale expected version conflicts, nothing overwritten.
        assertThatThrownBy(() -> registry.put(
                "acme", "erp-oauth", ERP, "op2", 99L))
                .isInstanceOf(OAuthClientException.class)
                .extracting(e -> ((OAuthClientException) e).kind())
                .isEqualTo(OAuthClientException.Kind.CONFLICT);
        assertThat(registry.get("acme", "erp-oauth").version())
                .isEqualTo(1);

        OAuthClientAdmin.Client rotated = registry.put("acme",
                "erp-oauth",
                draft("secret://tenant/erp-secret-2",
                        "https://idp.example.com/oauth2/token",
                        "ACTIVE"),
                "op2", 1L);
        assertThat(rotated.version()).isEqualTo(2);
        assertThat(rotated.createdBy()).isEqualTo("op1");
        assertThat(rotated.updatedBy()).isEqualTo("op2");
        assertThat(rotated.allowedPropagationModes())
                .containsExactly("NONE");
    }

    @Test
    void disableBlocksRuntimeAndDeleteNeedsDisabled() {
        registry.put("acme", "erp-oauth", ERP, "op1", null);
        assertThatThrownBy(() ->
                registry.delete("acme", "erp-oauth"))
                .isInstanceOf(OAuthClientException.class)
                .extracting(e -> ((OAuthClientException) e).kind())
                .isEqualTo(OAuthClientException.Kind.ACTIVE);

        registry.put("acme", "erp-oauth",
                draft("secret://tenant/erp-secret",
                        "https://idp.example.com/oauth/token",
                        "DISABLED"),
                "op2", 1L);
        assertThat(registry.resolveClient("acme", "erp-oauth"))
                .isEmpty();
        registry.delete("acme", "erp-oauth");
        assertThat(registry.list("acme").total()).isZero();
        assertThatThrownBy(() -> registry.get("acme", "erp-oauth"))
                .isInstanceOf(OAuthClientException.class)
                .extracting(e -> ((OAuthClientException) e).kind())
                .isEqualTo(OAuthClientException.Kind.NOT_FOUND);
    }

    @Test
    void crossTenantInvisibleEverywhere() {
        registry.put("acme", "erp-oauth", ERP, "op1", null);
        assertThat(registry.list("other").total()).isZero();
        assertThat(registry.resolveClient("other", "erp-oauth"))
                .isEmpty();
        assertThatThrownBy(() -> registry.get("other", "erp-oauth"))
                .isInstanceOf(OAuthClientException.class)
                .extracting(e -> ((OAuthClientException) e).kind())
                .isEqualTo(OAuthClientException.Kind.NOT_FOUND);
        assertThatThrownBy(() ->
                registry.delete("other", "erp-oauth"))
                .isInstanceOf(OAuthClientException.class);
        // Same key under another tenant is a separate client.
        assertThat(registry.put("other", "erp-oauth", ERP, "op9",
                null).version()).isEqualTo(1);
    }

    @Test
    void plainOrStorePathSecretRejectedNothingStored() {
        for (String bad : new String[] {
                "plain-client-secret-value",
                "secret://env/ERP_SECRET",
                "secret://vault/erp#secret",
                "secret://tenant/", "secret://tenant/a/b",
                "secret://tenant/a..b", ""}) {
            assertThatThrownBy(() -> registry.put("acme",
                    "erp-oauth",
                    draft(bad, "https://idp.example.com/token",
                            "ACTIVE"),
                    "op1", null))
                    .isInstanceOf(OAuthClientException.class)
                    .extracting(e ->
                            ((OAuthClientException) e).kind())
                    .isEqualTo(
                            OAuthClientException.Kind.INVALID);
        }
        // Legacy operator-binding reference is allowed.
        assertThat(registry.put("acme", "erp-oauth",
                draft("secret://erp-oauth-secret",
                        "https://idp.example.com/token", "ACTIVE"),
                "op1", null).clientSecretRef())
                .isEqualTo("secret://erp-oauth-secret");
        assertThat(jdbc.queryForObject(
                "select count(*) from oauth_client", Long.class))
                .isEqualTo(1L);
    }

    @Test
    void validationHttpsKeyModesStatus() {
        for (String badUrl : new String[] {
                "http://idp.example.com/token",
                "idp.example.com/token",
                "https://user:pass@idp.example.com/token",
                "https://idp.example.com/token#fragment", ""}) {
            assertThatThrownBy(() -> registry.put("acme",
                    "erp-oauth",
                    draft("secret://tenant/erp-secret", badUrl,
                            "ACTIVE"),
                    "op1", null))
                    .isInstanceOf(OAuthClientException.class);
        }
        for (String badKey : new String[] {"", "a/b", "-x",
                "a.b", "x".repeat(65)}) {
            assertThatThrownBy(() -> registry.put("acme", badKey,
                    ERP, "op1", null))
                    .isInstanceOf(OAuthClientException.class);
        }
        assertThatThrownBy(() -> registry.put("acme", "erp-oauth",
                new OAuthClientAdmin.ClientDraft(null,
                        "https://idp.example.com/token", null,
                        "erp-client", "secret://tenant/erp-secret",
                        "PRIVATE_KEY_JWT", null, null,
                        List.of("PASSTHROUGH"), "PAUSED"),
                "op1", null))
                .isInstanceOf(OAuthClientException.class);
        assertThat(registry.list("acme").total()).isZero();
    }

    private boolean mint(String token, String fingerprint) {
        var config = registry.resolveClient("acme", "erp-oauth")
                .orElseThrow();
        return registry.recordMinted(
                new OAuthTokenRevocationPort.Minted("acme",
                        "erp-oauth", config.registrationId(),
                        config.version(), fingerprint, token, null,
                        java.time.Instant.now().plusSeconds(3600),
                        config.revocationUrl(), config.clientId(),
                        config.clientSecretRef(),
                        config.authMethod()));
    }

    @Test
    void disableRevokesMintedAndReenableKeepsDenylist() {
        registry.put("acme", "erp-oauth", ERP, "op1", null);
        assertThat(mint("tok-live-1", "tenant:1")).isTrue();
        assertThat(registry.isTokenRevoked("acme", "erp-oauth",
                "tok-live-1")).isFalse();
        // Another tenant learns nothing from the denylist.
        assertThat(registry.isTokenRevoked("other", "erp-oauth",
                "tok-live-1")).isFalse();

        registry.put("acme", "erp-oauth",
                draft("secret://tenant/erp-secret",
                        "https://idp.example.com/oauth/token",
                        "DISABLED"),
                "op2", 1L);
        assertThat(registry.isTokenRevoked("acme", "erp-oauth",
                "tok-live-1")).isTrue();
        // No revocation endpoint registered: unsupported, and
        // the summary says so instead of claiming revoked.
        assertThat(registry.revocationSummary("acme", "erp-oauth"))
                .isEqualTo(new OAuthClientAdmin
                        .RevocationSummary(0, 0, 1));
        assertThatThrownBy(() -> registry.revocationSummary(
                "other", "erp-oauth"))
                .isInstanceOf(OAuthClientException.class)
                .extracting(e -> ((OAuthClientException) e).kind())
                .isEqualTo(OAuthClientException.Kind.NOT_FOUND);

        // Re-enable: the old hash stays denylisted, a fresh
        // mint under the new version is allowed.
        registry.put("acme", "erp-oauth",
                draft("secret://tenant/erp-secret",
                        "https://idp.example.com/oauth/token",
                        "ACTIVE"),
                "op2", 2L);
        assertThat(registry.isTokenRevoked("acme", "erp-oauth",
                "tok-live-1")).isTrue();
        assertThat(mint("tok-live-2", "tenant:1")).isTrue();
        // Token values are never stored in the ledger.
        assertThat(jdbc.queryForObject(
                "select count(*) from oauth_minted_token "
                        + "where token_ciphertext like '%tok-live%'",
                Long.class)).isZero();
    }

    @Test
    void rotateRevokesButDisplayNameEditDoesNot() {
        registry.put("acme", "erp-oauth", ERP, "op1", null);
        assertThat(mint("tok-a", "tenant:1")).isTrue();
        OAuthClientAdmin.ClientDraft renamed =
                new OAuthClientAdmin.ClientDraft("ERP renamed",
                        "https://idp.example.com/oauth/token",
                        null, "erp-client",
                        "secret://tenant/erp-secret",
                        "CLIENT_SECRET_POST", "read write",
                        "https://api.example.com",
                        List.of("NONE", "TOKEN_EXCHANGE"),
                        "ACTIVE");
        registry.put("acme", "erp-oauth", renamed, "op2", 1L);
        assertThat(registry.isTokenRevoked("acme", "erp-oauth",
                "tok-a")).isFalse();

        assertThat(mint("tok-b", "tenant:1")).isTrue();
        registry.put("acme", "erp-oauth",
                draft("secret://tenant/erp-secret-2",
                        "https://idp.example.com/oauth/token",
                        "ACTIVE"),
                "op2", 2L);
        assertThat(registry.isTokenRevoked("acme", "erp-oauth",
                "tok-a")).isTrue();
        assertThat(registry.isTokenRevoked("acme", "erp-oauth",
                "tok-b")).isTrue();
    }

    @Test
    void mintRacingDisableIsDiscardedAndDenylisted() {
        registry.put("acme", "erp-oauth", ERP, "op1", null);
        var config = registry.resolveClient("acme", "erp-oauth")
                .orElseThrow();
        registry.put("acme", "erp-oauth",
                draft("secret://tenant/erp-secret",
                        "https://idp.example.com/oauth/token",
                        "DISABLED"),
                "op2", 1L);
        boolean allowed = registry.recordMinted(
                new OAuthTokenRevocationPort.Minted("acme",
                        "erp-oauth", config.registrationId(),
                        config.version(), "tenant:1",
                        "tok-raced", null,
                        java.time.Instant.now().plusSeconds(3600),
                        null, "erp-client",
                        "secret://tenant/erp-secret",
                        "CLIENT_SECRET_POST"));
        assertThat(allowed).isFalse();
        assertThat(registry.isTokenRevoked("acme", "erp-oauth",
                "tok-raced")).isTrue();
    }

    @Test
    void revocationUrlValidatedHttps() {
        OAuthClientAdmin.ClientDraft bad =
                new OAuthClientAdmin.ClientDraft("ERP",
                        "https://idp.example.com/oauth/token",
                        null, "erp-client",
                        "secret://tenant/erp-secret",
                        "CLIENT_SECRET_POST", null, null, null,
                        "ACTIVE", "http://idp.example.com/revoke");
        assertThatThrownBy(() -> registry.put("acme", "erp-oauth",
                bad, "op1", null))
                .isInstanceOf(OAuthClientException.class);
        OAuthClientAdmin.ClientDraft good =
                new OAuthClientAdmin.ClientDraft("ERP",
                        "https://idp.example.com/oauth/token",
                        null, "erp-client",
                        "secret://tenant/erp-secret",
                        "CLIENT_SECRET_POST", null, null, null,
                        "ACTIVE",
                        "https://idp.example.com/oauth/revoke");
        assertThat(registry.put("acme", "erp-oauth", good, "op1",
                null).revocationUrl())
                .isEqualTo("https://idp.example.com/oauth/revoke");
    }
}
