package com.example.spike.secrets.infrastructure;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Creates the {@code oauth_client} table where Flyway does not
 * run (dev/default profile), mirroring
 * {@link TenantSecretSchemaInitializer}: the registry is plain
 * JDBC with no JPA entity, so under the default/dev profile
 * (Flyway off, Hibernate {@code ddl-auto=update} creating only
 * entity tables) the table would otherwise never exist.
 *
 * <p>The DDL is the Flyway V39 definition verbatim, made
 * idempotent. It runs <em>only</em> when
 * {@code spring.flyway.enabled=false}: under the postgres
 * profile Flyway owns the table via V39 and this bean is a
 * no-op, so it can never pre-create the table ahead of the
 * migration on a fresh database (V39 has no
 * {@code IF NOT EXISTS} and would fail) nor drift from the
 * migrated schema.
 */
@Component
public class OAuthClientSchemaInitializer
        implements InitializingBean {

    /** Flyway V39 DDL, verbatim apart from IF NOT EXISTS. */
    static final String CREATE_TABLE =
            "create table if not exists oauth_client ("
                    + "tenant_id varchar(255) not null, "
                    + "client_key varchar(64) not null, "
                    + "display_name varchar(255), "
                    + "token_url varchar(2048) not null, "
                    + "token_exchange_url varchar(2048), "
                    + "client_id varchar(512) not null, "
                    + "client_secret_ref varchar(512) not null, "
                    + "auth_method varchar(32) not null, "
                    + "scope varchar(1024), "
                    + "audience varchar(512), "
                    + "allowed_propagation_modes varchar(128) "
                    + "not null, "
                    + "status varchar(16) not null, "
                    + "version bigint not null, "
                    + "created_by varchar(255), "
                    + "updated_by varchar(255), "
                    + "created_at timestamp not null, "
                    + "updated_at timestamp not null, "
                    + "primary key (tenant_id, client_key))";

    private final JdbcTemplate jdbc;
    private final Environment environment;

    public OAuthClientSchemaInitializer(JdbcTemplate jdbc,
                                        Environment environment) {
        this.jdbc = jdbc;
        this.environment = environment;
    }

    @Override
    public void afterPropertiesSet() {
        // Default true matches Spring Boot: with Flyway enabled
        // (postgres profile, or no explicit setting) V39 owns
        // the table and this must not touch the schema.
        boolean flywayEnabled = environment.getProperty(
                "spring.flyway.enabled", Boolean.class, true);
        if (!flywayEnabled) {
            jdbc.execute(CREATE_TABLE);
        }
    }
}
