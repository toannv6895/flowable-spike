package com.example.spike;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Real-PostgreSQL proof for the {@code postgres} profile: Flyway baseline,
 * Hibernate validate, Flowable engine schema, seed, actuator health, then a
 * restart on the same database proving seeds are idempotent and data
 * survives. Gated on SPIKE_POSTGRES_TEST_URL so the normal H2 suite skips it;
 * run it against a throwaway PostgreSQL 17, e.g.
 * SPIKE_POSTGRES_TEST_URL=jdbc:postgresql://localhost:5432/orchestrate_test
 * SPIKE_POSTGRES_TEST_USERNAME=... SPIKE_POSTGRES_TEST_PASSWORD=...
 * mvn -Dtest=PostgresProfileTest test
 */
@EnabledIfEnvironmentVariable(named = "SPIKE_POSTGRES_TEST_URL", matches = ".+")
class PostgresProfileTest {

    private ConfigurableApplicationContext boot() {
        // application-postgres.properties resolves ${SPRING_DATASOURCE_*}
        // placeholders; feed them from the test env vars.
        System.setProperty("SPRING_DATASOURCE_URL", System.getenv("SPIKE_POSTGRES_TEST_URL"));
        System.setProperty("SPRING_DATASOURCE_USERNAME",
                System.getenv().getOrDefault("SPIKE_POSTGRES_TEST_USERNAME", "postgres"));
        System.setProperty("SPRING_DATASOURCE_PASSWORD",
                System.getenv().getOrDefault("SPIKE_POSTGRES_TEST_PASSWORD", ""));
        return new SpringApplicationBuilder(SpikeApplication.class)
                .web(WebApplicationType.SERVLET)
                .profiles("postgres")
                .properties(Map.of(
                        "server.port", "0",
                        "spring.datasource.url", System.getenv("SPIKE_POSTGRES_TEST_URL"),
                        "spring.datasource.username",
                        System.getenv().getOrDefault("SPIKE_POSTGRES_TEST_USERNAME", "postgres"),
                        "spring.datasource.password",
                        System.getenv().getOrDefault("SPIKE_POSTGRES_TEST_PASSWORD", "")))
                .run();
    }

    @Test
    void flywayValidateSeedAndRestartOnRealPostgres() throws Exception {
        long workspacesAfterFirstBoot;
        int migrationsAfterFirstBoot;
        try (var context = boot()) {
            var jdbc = context.getBean(JdbcTemplate.class);
            // Flyway applied every migration (V1..V16 at time of
            // writing; assert a floor so new migrations do not stale
            // this test again).
            migrationsAfterFirstBoot = jdbc.queryForObject(
                    "select count(*) from flyway_schema_history where success",
                    Integer.class);
            assertTrue(migrationsAfterFirstBoot >= 14,
                    "migrations applied: " + migrationsAfterFirstBoot);
            // App tables exist (spot-check across modules) and Flowable
            // engine tables were created by the engine schema update.
            assertTrue(tableExists(jdbc, "design_workspace"));
            assertTrue(tableExists(jdbc, "form_file"));
            assertTrue(tableExists(jdbc, "identity_provider_config"));
            assertTrue(tableExists(jdbc, "act_re_procdef"));
            // Actuator health UP (bean-level; HTTP layer is covered by
            // PlatformAwsTest MockMvc).
            var health = context.getBean(
                    org.springframework.boot.health.actuate.endpoint.HealthEndpoint.class).health();
            assertEquals("UP", health.getStatus().getCode());
            // Marker row that must survive the restart.
            jdbc.update("insert into design_workspace"
                    + " (tenant_id, workspace_key, name, version, created_at, updated_at)"
                    + " values ('default', 'pg-restart-marker', 'marker', 1, now(), now())"
                    + " on conflict (tenant_id, workspace_key, version) do nothing");
            workspacesAfterFirstBoot = jdbc.queryForObject(
                    "select count(*) from design_workspace", Long.class);
        }

        try (var context = boot()) {
            var jdbc = context.getBean(JdbcTemplate.class);
            // No duplicate seed rows, marker intact, no re-migration.
            assertEquals(workspacesAfterFirstBoot, jdbc.queryForObject(
                    "select count(*) from design_workspace", Long.class));
            assertEquals(1, jdbc.queryForObject(
                    "select count(*) from design_workspace"
                            + " where workspace_key = 'pg-restart-marker'",
                    Integer.class));
            assertEquals(migrationsAfterFirstBoot, jdbc.queryForObject(
                    "select count(*) from flyway_schema_history where success",
                    Integer.class));
        }
    }

    private boolean tableExists(JdbcTemplate jdbc, String table) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists (select 1 from information_schema.tables"
                        + " where table_schema = 'public' and table_name = ?)",
                Boolean.class, table));
    }
}
