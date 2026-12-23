package com.example.spike.secrets.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;

/**
 * QA hub-inspect-2 §6.2 pin: {@code tenant_secret} exists where
 * Flyway is off (dev/default profile), and the initializer never
 * touches the schema where Flyway owns it (postgres profile), so
 * it cannot pre-create the table ahead of migration V31.
 */
class TenantSecretSchemaInitializerTest {

    private JdbcTemplate freshJdbc() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:tenant-secret-schema-"
                + System.nanoTime() + ";DB_CLOSE_DELAY=-1");
        return new JdbcTemplate(dataSource);
    }

    private boolean tableExists(JdbcTemplate jdbc) {
        Long count = jdbc.queryForObject(
                "select count(*) from information_schema.tables"
                        + " where lower(table_name) = 'tenant_secret'",
                Long.class);
        return count != null && count > 0;
    }

    @Test
    void flywayOffCreatesTableIdempotently() {
        JdbcTemplate jdbc = freshJdbc();
        MockEnvironment env = new MockEnvironment()
                .withProperty("spring.flyway.enabled", "false");
        TenantSecretSchemaInitializer initializer =
                new TenantSecretSchemaInitializer(jdbc, env);

        assertThat(tableExists(jdbc)).isFalse();
        initializer.afterPropertiesSet();
        assertThat(tableExists(jdbc)).isTrue();
        // Restart against the same database must not fail.
        initializer.afterPropertiesSet();
        assertThat(tableExists(jdbc)).isTrue();
        // V31 shape: composite primary key (tenant_id, name).
        jdbc.update("insert into tenant_secret (tenant_id, name,"
                + " ciphertext, kid, version, created_at, updated_at)"
                + " values ('acme', 'tok', 'enc:v2:current:x',"
                + " 'current', 1, current_timestamp,"
                + " current_timestamp)");
        assertThat(jdbc.queryForObject(
                "select count(*) from tenant_secret", Long.class))
                .isEqualTo(1L);
    }

    @Test
    void flywayOnOrUnsetLeavesSchemaToMigration() {
        for (MockEnvironment env : new MockEnvironment[] {
                new MockEnvironment().withProperty(
                        "spring.flyway.enabled", "true"),
                new MockEnvironment()}) {
            JdbcTemplate jdbc = freshJdbc();
            new TenantSecretSchemaInitializer(jdbc, env)
                    .afterPropertiesSet();
            assertThat(tableExists(jdbc)).isFalse();
        }
    }
}
