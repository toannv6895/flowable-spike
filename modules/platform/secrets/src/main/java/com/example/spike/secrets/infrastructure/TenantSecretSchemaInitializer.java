package com.example.spike.secrets.infrastructure;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Creates the {@code tenant_secret} table where Flyway does not
 * run (QA hub-inspect-2 §6.2). The store is plain JDBC with no JPA
 * entity, so under the default/dev profile (Flyway off, Hibernate
 * {@code ddl-auto=update} creating only entity tables) the table
 * never existed and every secret operation failed with a 500
 * {@code BadSqlGrammarException} once a key was configured.
 *
 * <p>The DDL is the Flyway V31 definition verbatim, made
 * idempotent. It runs <em>only</em> when
 * {@code spring.flyway.enabled=false} (dev/default): under the
 * postgres profile Flyway owns the table via V31 and this bean is
 * a no-op, so it can never pre-create the table ahead of the
 * migration on a fresh database (V31 has no {@code IF NOT EXISTS}
 * and would fail) nor drift from the migrated schema. A JPA
 * entity was rejected for the same reason the table is JDBC: an
 * {@code Instant} entity field maps to
 * {@code timestamp with time zone} while V31 declares plain
 * {@code timestamp}, which risks Hibernate {@code validate}
 * failing on PostgreSQL.
 */
@Component
public class TenantSecretSchemaInitializer
        implements InitializingBean {

    /** Flyway V31 DDL, verbatim apart from IF NOT EXISTS. */
    static final String CREATE_TABLE =
            "create table if not exists tenant_secret ("
                    + "tenant_id varchar(255) not null, "
                    + "name varchar(128) not null, "
                    + "ciphertext text not null, "
                    + "kid varchar(64) not null, "
                    + "version bigint not null, "
                    + "created_by varchar(255), "
                    + "updated_by varchar(255), "
                    + "created_at timestamp not null, "
                    + "updated_at timestamp not null, "
                    + "primary key (tenant_id, name))";

    private final JdbcTemplate jdbc;
    private final Environment environment;

    public TenantSecretSchemaInitializer(JdbcTemplate jdbc,
                                         Environment environment) {
        this.jdbc = jdbc;
        this.environment = environment;
    }

    @Override
    public void afterPropertiesSet() {
        // Default true matches Spring Boot: with Flyway enabled
        // (postgres profile, or no explicit setting) V31 owns the
        // table and this must not touch the schema.
        boolean flywayEnabled = environment.getProperty(
                "spring.flyway.enabled", Boolean.class, true);
        if (!flywayEnabled) {
            jdbc.execute(CREATE_TABLE);
        }
    }
}
