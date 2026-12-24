package com.example.spike.secrets.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Base64;

import com.example.spike.secrets.api.BoundSecretPort;
import com.example.spike.secrets.api.SecretContext;
import com.example.spike.secrets.api.SecretLookup;
import com.example.spike.secrets.api.SecretRefs;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Bound-secret gate pins (design 2026-12-24 D3/D4): tenant
 * store resolves only inside the context tenant with the
 * right purpose/destination shape and carries a
 * {@code tenant:<version>} fingerprint that changes on
 * rotation; legacy references delegate to the operator
 * binding with an {@code op:<sha256>} fingerprint; every
 * out-of-scope shape is the same generic failure.
 */
class BoundSecretResolverTest {

    private static final String KEY = Base64.getEncoder()
            .encodeToString(new byte[32]);
    private static final SecretContext OUTBOUND =
            SecretContext.tenant("acme",
                    SecretContext.Purpose.SERVICE_OAUTH2,
                    SecretContext.Destination.fromUrl(
                            "https://idp.example.com/token"));

    private TenantSecretStoreService store;
    private BoundSecretResolver bound;

    @BeforeEach
    void setUp() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:bound-secret-"
                + System.nanoTime() + ";DB_CLOSE_DELAY=-1");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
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
        SecretLookup legacy = new SecretLookup() {
            @Override
            public String resolveOrNull(SecretContext context,
                                        String secretRef) {
                return "secret://legacy-name".equals(secretRef)
                        ? "legacy-value" : null;
            }

            @Override
            public boolean isReference(String value) {
                return value != null
                        && value.startsWith("secret://");
            }
        };
        store = new TenantSecretStoreService(jdbc,
                new TenantSecretCrypto(KEY), legacy);
        bound = new BoundSecretResolver(store, legacy);
        store.put("acme", "erp-secret", "value-1", "op1");
    }

    @Test
    void tenantStoreResolvesWithVersionFingerprint() {
        BoundSecretPort.ResolvedSecret resolved =
                bound.resolveBound(OUTBOUND,
                        "secret://tenant/erp-secret");
        assertThat(resolved.value()).isEqualTo("value-1");
        assertThat(resolved.fingerprint()).isEqualTo("tenant:1");

        store.put("acme", "erp-secret", "value-2", "op2");
        BoundSecretPort.ResolvedSecret rotated =
                bound.resolveBound(OUTBOUND,
                        "secret://tenant/erp-secret");
        assertThat(rotated.value()).isEqualTo("value-2");
        assertThat(rotated.fingerprint()).isEqualTo("tenant:2");

        // Inbound purpose with no destination resolves too.
        assertThat(bound.resolveBound(SecretContext.tenant(
                "acme", SecretContext.Purpose.CHANNEL_INBOUND,
                null), "secret://tenant/erp-secret").value())
                .isEqualTo("value-2");
    }

    @Test
    void legacyDelegatesWithOperatorFingerprint() {
        BoundSecretPort.ResolvedSecret resolved =
                bound.resolveBound(OUTBOUND, "secret://legacy-name");
        assertThat(resolved.value()).isEqualTo("legacy-value");
        assertThat(resolved.fingerprint()).startsWith("op:")
                .hasSize(3 + 64);
        // A legacy name never reaches the tenant store.
        assertThatThrownBy(() -> bound.resolveBound(OUTBOUND,
                "secret://erp-secret"))
                .isInstanceOf(BoundSecretPort
                        .SecretNotFoundException.class);
    }

    @Test
    void everyOutOfScopeShapeIsTheSameGenericFailure() {
        SecretContext[] contexts = {
                SecretContext.tenant("other",
                        SecretContext.Purpose.SERVICE_OAUTH2,
                        OUTBOUND.destination()),
                SecretContext.tenant("acme",
                        SecretContext.Purpose.SERVICE_OAUTH2, null),
                SecretContext.tenant("acme",
                        SecretContext.Purpose.CHANNEL_INBOUND,
                        OUTBOUND.destination()),
                SecretContext.operator(
                        SecretContext.Purpose.OPERATOR,
                        OUTBOUND.destination()),
                SecretContext.tenant("acme",
                        SecretContext.Purpose.OPERATOR,
                        OUTBOUND.destination()),
                null};
        for (SecretContext context : contexts) {
            assertThatThrownBy(() -> bound.resolveBound(context,
                    "secret://tenant/erp-secret"))
                    .isInstanceOf(BoundSecretPort
                            .SecretNotFoundException.class)
                    .hasMessage("Secret not found for the "
                            + "requested scope");
        }
        for (String ref : new String[] {
                "secret://tenant/missing", "secret://tenant/a/b",
                "secret://env/ERP_SECRET", "plain-value", ""}) {
            assertThatThrownBy(() ->
                    bound.resolveBound(OUTBOUND, ref))
                    .isInstanceOf(BoundSecretPort
                            .SecretNotFoundException.class);
        }
    }

    @Test
    void governanceGitPurposeResolvesAndFailsGeneric() {
        // Git slice cases on the unified resolver: exact
        // GOVERNANCE_GIT destination resolves inside the tenant,
        // cross-tenant / operator origin / missing destination
        // are the same generic failure (no oracle).
        SecretContext git = SecretContext.tenant("acme",
                SecretContext.Purpose.GOVERNANCE_GIT,
                SecretContext.Destination.of("https",
                        "github.com", 443));
        assertThat(bound.resolveBound(git,
                "secret://tenant/erp-secret").value())
                .isEqualTo("value-1");
        for (SecretContext context : new SecretContext[] {
                SecretContext.tenant("other",
                        SecretContext.Purpose.GOVERNANCE_GIT,
                        git.destination()),
                SecretContext.operator(
                        SecretContext.Purpose.GOVERNANCE_GIT,
                        git.destination()),
                SecretContext.tenant("acme",
                        SecretContext.Purpose.GOVERNANCE_GIT,
                        null)}) {
            assertThatThrownBy(() -> bound.resolveBound(context,
                    "secret://tenant/erp-secret"))
                    .isInstanceOf(BoundSecretPort
                            .SecretNotFoundException.class)
                    .hasMessage("Secret not found for the "
                            + "requested scope");
        }
        assertThatThrownBy(() -> bound.resolveBound(git,
                "secret://tenant/../x"))
                .isInstanceOf(BoundSecretPort
                        .SecretNotFoundException.class);
    }

    @Test
    void tenantStoreGrammarIsOneParser() {
        assertThat(SecretRefs.tenantStoreName(
                "secret://tenant/git.token-1"))
                .isEqualTo("git.token-1");
        assertThat(SecretRefs.tenantStoreName(
                "secret://tenant/a..b")).isNull();
        assertThat(SecretRefs.tenantStoreName(
                "secret://tenant/a/b")).isNull();
        assertThat(SecretRefs.tenantStoreName(
                " secret://tenant/a")).isNull();
        assertThat(SecretRefs.tenantStoreName(
                "secret://tenant/a%20b")).isNull();
        // Legacy tenant grammar never accepts a dot (the old
        // governance regex divergence is closed).
        assertThat(SecretRefs.tenantName("secret://git.token"))
                .isNull();
    }
}
