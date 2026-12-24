package com.example.spike.secrets.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;

/**
 * Pin mirroring TenantSecretSchemaInitializerTest:
 * {@code oauth_client} exists where Flyway is off
 * (dev/default profile), and the initializer never touches the
 * schema where Flyway owns it (postgres profile), so it cannot
 * pre-create the table ahead of migration V43.
 */
class OAuthClientSchemaInitializerTest {

    private JdbcTemplate freshJdbc() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:oauth-client-schema-"
                + System.nanoTime() + ";DB_CLOSE_DELAY=-1");
        return new JdbcTemplate(dataSource);
    }

    private boolean tableExists(JdbcTemplate jdbc) {
        Long count = jdbc.queryForObject(
                "select count(*) from information_schema.tables"
                        + " where lower(table_name) = 'oauth_client'",
                Long.class);
        return count != null && count > 0;
    }

    @Test
    void flywayOffCreatesTableIdempotently() {
        JdbcTemplate jdbc = freshJdbc();
        MockEnvironment env = new MockEnvironment()
                .withProperty("spring.flyway.enabled", "false");
        OAuthClientSchemaInitializer initializer =
                new OAuthClientSchemaInitializer(jdbc, env);

        assertThat(tableExists(jdbc)).isFalse();
        initializer.afterPropertiesSet();
        assertThat(tableExists(jdbc)).isTrue();
        initializer.afterPropertiesSet();
        assertThat(tableExists(jdbc)).isTrue();
        jdbc.update("insert into oauth_client (tenant_id, "
                + "client_key, token_url, client_id, "
                + "client_secret_ref, auth_method, "
                + "allowed_propagation_modes, status, version, "
                + "created_at, updated_at) values "
                + "('acme', 'erp', "
                + "'https://idp.example.com/token', 'client-1', "
                + "'secret://tenant/erp-secret', "
                + "'CLIENT_SECRET_POST', 'NONE', 'ACTIVE', 1, "
                + "current_timestamp, current_timestamp)");
        assertThat(jdbc.queryForObject(
                "select count(*) from oauth_client", Long.class))
                .isEqualTo(1L);
        // V46: revocation columns + minted-token ledger.
        assertThat(jdbc.queryForObject(
                "select count(*) from information_schema.columns"
                        + " where lower(table_name) = 'oauth_client'"
                        + " and lower(column_name) in"
                        + " ('revocation_url', 'registration_id')",
                Long.class)).isEqualTo(2L);
        assertThat(jdbc.queryForObject(
                "select count(*) from information_schema.tables"
                        + " where lower(table_name)"
                        + " = 'oauth_minted_token'",
                Long.class)).isEqualTo(1L);
    }

    @Test
    void flywayOnOrUnsetLeavesSchemaToMigration() {
        for (MockEnvironment env : new MockEnvironment[] {
                new MockEnvironment().withProperty(
                        "spring.flyway.enabled", "true"),
                new MockEnvironment()}) {
            JdbcTemplate jdbc = freshJdbc();
            new OAuthClientSchemaInitializer(jdbc, env)
                    .afterPropertiesSet();
            assertThat(tableExists(jdbc)).isFalse();
        }
    }
}
