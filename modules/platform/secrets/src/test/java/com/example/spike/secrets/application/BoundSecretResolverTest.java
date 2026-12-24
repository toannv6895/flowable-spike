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
 * Bound secret port pins (design 2026-12-24 D3/D4): tenant
 * store resolves only inside the context tenant with a version
 * fingerprint, operator refs keep binding semantics with a
 * hash fingerprint, and every failure is the same generic
 * SECRET_NOT_FOUND without the reference or value.
 */
class BoundSecretResolverTest {

    private static final String KEY = Base64.getEncoder()
            .encodeToString(new byte[32]);

    private TenantSecretStoreService store;
    private BoundSecretResolver bound;

    private static SecretContext gitContext(String tenant) {
        return SecretContext.tenant(tenant,
                SecretContext.Purpose.GOVERNANCE_GIT,
                SecretContext.Destination.of("https",
                        "github.com", 443));
    }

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
        TenantSecretCrypto crypto = new TenantSecretCrypto(KEY);
        SecretLookup legacy = new SecretLookup() {
            @Override
            public String resolveOrNull(SecretContext context,
                                        String secretRef) {
                return "secret://legacy-name".equals(secretRef)
                        && context.purpose()
                                == SecretContext.Purpose
                                        .GOVERNANCE_GIT
                        ? "legacy-value" : null;
            }

            @Override
            public boolean isReference(String value) {
                return value != null
                        && value.startsWith("secret://");
            }
        };
        store = new TenantSecretStoreService(jdbc, crypto,
                legacy);
        bound = new BoundSecretResolver(jdbc, crypto, legacy);
    }

    @Test
    void tenantStoreResolvesWithVersionFingerprint() {
        store.put("acme", "git.token", "fixture-value", "op");
        BoundSecretPort.ResolvedSecret resolved =
                bound.resolveBound(gitContext("acme"),
                        "secret://tenant/git.token");
        assertThat(resolved.value()).isEqualTo("fixture-value");
        assertThat(resolved.fingerprint()).isEqualTo("tenant:1");
        store.put("acme", "git.token", "rotated-value", "op");
        BoundSecretPort.ResolvedSecret rotated =
                bound.resolveBound(gitContext("acme"),
                        "secret://tenant/git.token");
        assertThat(rotated.value()).isEqualTo("rotated-value");
        assertThat(rotated.fingerprint()).isEqualTo("tenant:2");
    }

    @Test
    void crossTenantAndOperatorOriginFailGeneric() {
        store.put("acme", "git-token", "fixture-value", "op");
        assertThatThrownBy(() -> bound.resolveBound(
                gitContext("other"),
                "secret://tenant/git-token"))
                .hasMessage("SECRET_NOT_FOUND");
        assertThatThrownBy(() -> bound.resolveBound(
                SecretContext.operator(
                        SecretContext.Purpose.GOVERNANCE_GIT,
                        SecretContext.Destination.of("https",
                                "github.com", 443)),
                "secret://tenant/git-token"))
                .hasMessage("SECRET_NOT_FOUND");
        assertThatThrownBy(() -> bound.resolveBound(
                SecretContext.tenant("acme",
                        SecretContext.Purpose.GOVERNANCE_GIT,
                        null),
                "secret://tenant/git-token"))
                .hasMessage("SECRET_NOT_FOUND");
    }

    @Test
    void operatorRefResolvesWithHashFingerprint() {
        BoundSecretPort.ResolvedSecret resolved =
                bound.resolveBound(gitContext("acme"),
                        "secret://legacy-name");
        assertThat(resolved.value()).isEqualTo("legacy-value");
        assertThat(resolved.fingerprint())
                .startsWith("op:")
                .doesNotContain("legacy-value");
        assertThatThrownBy(() -> bound.resolveBound(
                gitContext("acme"), "secret://env/FOO"))
                .hasMessage("SECRET_NOT_FOUND");
        assertThatThrownBy(() -> bound.resolveBound(
                gitContext("acme"), "secret://tenant/../x"))
                .hasMessage("SECRET_NOT_FOUND");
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
        assertThat(SecretRefs.tenantName("secret://git.token"))
                .isNull();
    }
}
