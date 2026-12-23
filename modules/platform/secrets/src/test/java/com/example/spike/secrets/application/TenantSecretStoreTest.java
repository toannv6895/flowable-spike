package com.example.spike.secrets.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Base64;

import com.example.spike.secrets.api.SecretContext;
import com.example.spike.secrets.api.SecretLookup;
import com.example.spike.secrets.api.TenantSecrets;
import com.example.spike.secrets.api.TenantSecrets.TenantSecretException;
import com.example.spike.secrets.infrastructure.SecretVaultProperties;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;

/**
 * Tenant secret store pins (design §5.2/§6.6): write-only
 * metadata, AES-GCM at rest (DB never holds plaintext), tenant
 * isolation, rotate/delete taking effect immediately, legacy
 * scheme unchanged and unable to reach the store, and
 * fail-closed when no encryption key is configured.
 */
class TenantSecretStoreTest {

    private static final String KEY = Base64.getEncoder()
            .encodeToString(new byte[32]);
    private static final String OTHER_KEY = Base64.getEncoder()
            .encodeToString(filled());
    private static final String VALUE = "s3cr3t-value-1";
    private static final String ROTATED = "s3cr3t-value-2";

    private JdbcTemplate jdbc;
    private TenantSecretStoreService store;

    private static byte[] filled() {
        byte[] bytes = new byte[32];
        java.util.Arrays.fill(bytes, (byte) 7);
        return bytes;
    }

    private static SecretLookup legacyStub() {
        return new SecretLookup() {
            @Override
            public String resolveOrNull(SecretContext context,
                                        String secretRef) {
                return "secret://legacy-name".equals(secretRef)
                        ? "legacy-value" : null;
            }

            @Override
            public boolean isReference(String value) {
                return value != null && value.startsWith("secret://");
            }
        };
    }

    @BeforeEach
    void setUp() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:tenant-secret-"
                + System.nanoTime() + ";DB_CLOSE_DELAY=-1");
        jdbc = new JdbcTemplate(dataSource);
        // Same DDL shape as Flyway V31.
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
        store = new TenantSecretStoreService(jdbc,
                new TenantSecretCrypto(KEY), legacyStub());
    }

    @Test
    void putResolveRotateDeleteWithinTenant() {
        TenantSecrets.Metadata created =
                store.put("acme", "erp-token", VALUE, "op1");
        assertThat(created.version()).isEqualTo(1);
        assertThat(created.createdBy()).isEqualTo("op1");
        assertThat(store.resolveForTenant("acme",
                "secret://tenant/erp-token")).isEqualTo(VALUE);

        TenantSecrets.Metadata rotated =
                store.put("acme", "erp-token", ROTATED, "op2");
        assertThat(rotated.version()).isEqualTo(2);
        assertThat(rotated.createdBy()).isEqualTo("op1");
        assertThat(rotated.updatedBy()).isEqualTo("op2");
        assertThat(store.resolveForTenant("acme",
                "secret://tenant/erp-token")).isEqualTo(ROTATED);

        store.delete("acme", "erp-token");
        assertThat(store.resolveForTenant("acme",
                "secret://tenant/erp-token")).isNull();
        assertThat(store.list("acme").total()).isZero();
        assertThatThrownBy(() -> store.delete("acme", "erp-token"))
                .isInstanceOf(TenantSecretException.class)
                .extracting(e -> ((TenantSecretException) e).kind())
                .isEqualTo(TenantSecretException.Kind.NOT_FOUND);
    }

    @Test
    void databaseNeverHoldsPlaintextAndMetadataHasNoValue() {
        store.put("acme", "erp-token", VALUE, "op1");
        String ciphertext = jdbc.queryForObject(
                "select ciphertext from tenant_secret "
                        + "where tenant_id = 'acme'",
                String.class);
        assertThat(ciphertext).startsWith("enc:v2:current:")
                .doesNotContain(VALUE);
        TenantSecrets.Listing listing = store.list("acme");
        assertThat(listing.total()).isEqualTo(1);
        assertThat(listing.items().get(0).toString())
                .doesNotContain(VALUE);
    }

    @Test
    void crossTenantIsInvisibleAndCannotDeleteOrOverwrite() {
        store.put("acme", "erp-token", VALUE, "op1");
        assertThat(store.resolveForTenant("other",
                "secret://tenant/erp-token")).isNull();
        assertThat(store.list("other").total()).isZero();
        assertThatThrownBy(() -> store.delete("other", "erp-token"))
                .isInstanceOf(TenantSecretException.class)
                .extracting(e -> ((TenantSecretException) e).kind())
                .isEqualTo(TenantSecretException.Kind.NOT_FOUND);
        // Same name under another tenant is a separate secret.
        store.put("other", "erp-token", ROTATED, "op9");
        assertThat(store.resolveForTenant("acme",
                "secret://tenant/erp-token")).isEqualTo(VALUE);
        assertThat(store.resolveForTenant("other",
                "secret://tenant/erp-token")).isEqualTo(ROTATED);
    }

    @Test
    void transplantedCiphertextFailsAuthentication() {
        store.put("acme", "erp-token", VALUE, "op1");
        jdbc.update("insert into tenant_secret select 'other', name, "
                + "ciphertext, kid, version, created_by, updated_by, "
                + "created_at, updated_at from tenant_secret "
                + "where tenant_id = 'acme'");
        assertThatThrownBy(() -> store.resolveForTenant("other",
                "secret://tenant/erp-token"))
                .isInstanceOf(TenantSecretException.class)
                .extracting(e -> ((TenantSecretException) e).kind())
                .isEqualTo(TenantSecretException.Kind.UNAVAILABLE);
    }

    @Test
    void legacySchemeUnchangedAndCannotReachStore() {
        store.put("acme", "legacy-name", VALUE, "op1");
        // Tenant context + legacy ref: platform resolver, not store.
        assertThat(store.resolveForTenant("acme",
                "secret://legacy-name")).isEqualTo("legacy-value");
        // Legacy resolver alone never resolves the tenant scheme.
        MockEnvironment env = new MockEnvironment()
                .withProperty("sr.secrets.legacy-name", "cfg-value");
        PlatformSecretResolver legacy = new PlatformSecretResolver(
                env, new SecretVaultProperties(), null);
        assertThat(legacy.resolveOrNull(
                SecretContext.operator(
                        SecretContext.Purpose.OPERATOR),
                "secret://legacy-name"))
                .isEqualTo("cfg-value");
        assertThat(legacy.resolveOrNull(
                SecretContext.operator(
                        SecretContext.Purpose.OPERATOR),
                "secret://tenant/legacy-name"))
                .isNull();
        assertThatThrownBy(() -> legacy.resolve(
                SecretContext.operator(
                        SecretContext.Purpose.OPERATOR),
                "secret://tenant/legacy-name"))
                .isInstanceOf(RuntimeException.class);
        assertThat(legacy.resolveOrNull(
                SecretContext.operator(
                        SecretContext.Purpose.OPERATOR),
                "secret://env/TENANT_SECRET_ENCRYPTION_KEY")).isNull();
    }

    @Test
    void validationRejectsBadNameBlankAndOversize() {
        for (String bad : new String[] {"", "../x", "a/b", "-x",
                "a..b", "x".repeat(129)}) {
            assertThatThrownBy(() -> store.put("acme", bad, VALUE, "op"))
                    .isInstanceOf(TenantSecretException.class)
                    .extracting(e -> ((TenantSecretException) e).kind())
                    .isEqualTo(TenantSecretException.Kind.INVALID);
        }
        assertThatThrownBy(() -> store.put("acme", "ok", "  ", "op"))
                .isInstanceOf(TenantSecretException.class);
        assertThatThrownBy(() -> store.put("acme", "ok",
                "x".repeat(16 * 1024 + 1), "op"))
                .isInstanceOf(TenantSecretException.class);
        assertThat(store.list("acme").total()).isZero();
    }

    @Test
    void noKeyDisablesStoreFailClosedNeverPlain() {
        TenantSecretStoreService disabled =
                new TenantSecretStoreService(jdbc,
                        new TenantSecretCrypto(null), legacyStub());
        assertThat(disabled.enabled()).isFalse();
        assertThatThrownBy(() -> disabled.put("acme", "k", VALUE, "op"))
                .isInstanceOf(TenantSecretException.class)
                .extracting(e -> ((TenantSecretException) e).kind())
                .isEqualTo(TenantSecretException.Kind.UNAVAILABLE);
        assertThatThrownBy(() -> disabled.list("acme"))
                .isInstanceOf(TenantSecretException.class);
        assertThatThrownBy(() -> disabled.resolveForTenant("acme",
                "secret://tenant/k"))
                .isInstanceOf(TenantSecretException.class);
        assertThat(jdbc.queryForObject(
                "select count(*) from tenant_secret", Long.class))
                .isZero();
    }

    @Test
    void prodWithoutKeyIsDisabledAndEnvFallbackRefused() {
        MockEnvironment prod = new MockEnvironment();
        prod.setActiveProfiles("prod");
        TenantSecretCrypto crypto =
                new TenantSecretCrypto(prod, legacyStub());
        assertThat(crypto.enabled()).isFalse();

        MockEnvironment prodEnv = new MockEnvironment()
                .withProperty("TENANT_SECRET_ENCRYPTION_KEY", KEY);
        prodEnv.setActiveProfiles("prod");
        assertThatThrownBy(() -> new TenantSecretCrypto(prodEnv,
                legacyStub())).isInstanceOf(IllegalStateException.class);

        MockEnvironment selfRef = new MockEnvironment().withProperty(
                TenantSecretCrypto.KEY_REF_PROPERTY,
                "secret://tenant/kek");
        selfRef.setActiveProfiles("prod");
        assertThatThrownBy(() -> new TenantSecretCrypto(selfRef,
                legacyStub())).isInstanceOf(IllegalStateException.class);

        MockEnvironment unresolvable = new MockEnvironment()
                .withProperty(TenantSecretCrypto.KEY_REF_PROPERTY,
                        "secret://missing-kek");
        unresolvable.setActiveProfiles("prod");
        assertThatThrownBy(() -> new TenantSecretCrypto(unresolvable,
                legacyStub())).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void kekRotationReadsPreviousWritesCurrent() {
        store.put("acme", "erp-token", VALUE, "op1");
        TenantSecretStoreService rotated =
                new TenantSecretStoreService(jdbc,
                        new TenantSecretCrypto(OTHER_KEY, "v2",
                                KEY, "current"),
                        legacyStub());
        assertThat(rotated.resolveForTenant("acme",
                "secret://tenant/erp-token")).isEqualTo(VALUE);
        rotated.put("acme", "erp-token", ROTATED, "op2");
        // Old key alone can no longer read the rotated value.
        assertThatThrownBy(() -> store.resolveForTenant("acme",
                "secret://tenant/erp-token"))
                .isInstanceOf(TenantSecretException.class);
    }
}
