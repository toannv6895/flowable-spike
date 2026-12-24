package com.example.spike.secrets.infrastructure;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Creates the {@code oauth_client} and
 * {@code oauth_minted_token} tables where Flyway does not
 * run (dev/default profile), mirroring
 * {@link TenantSecretSchemaInitializer}: the registry is plain
 * JDBC with no JPA entity, so under the default/dev profile
 * (Flyway off, Hibernate {@code ddl-auto=update} creating only
 * entity tables) the tables would otherwise never exist.
 *
 * <p>The DDL is the Flyway V43 + V48 definition, made
 * idempotent (including {@code add column if not exists} for
 * a dev database created before V48). It runs <em>only</em>
 * when {@code spring.flyway.enabled=false}: under the
 * postgres profile Flyway owns the schema via V43/V48 and
 * this bean is a no-op, so it can never pre-create a table
 * ahead of its migration on a fresh database nor drift from
 * the migrated schema.
 */
@Component
public class OAuthClientSchemaInitializer
        implements InitializingBean {

    /** Flyway V43 + V48 DDL, apart from IF NOT EXISTS. */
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
                    + "revocation_url varchar(2048), "
                    + "registration_id varchar(64), "
                    + "primary key (tenant_id, client_key))";

    static final String ADD_REVOCATION_URL =
            "alter table oauth_client add column if not exists "
                    + "revocation_url varchar(2048)";

    static final String ADD_REGISTRATION_ID =
            "alter table oauth_client add column if not exists "
                    + "registration_id varchar(64)";

    /** Minted-token ledger (V48); hash-keyed, see service. */
    static final String CREATE_MINTED_TABLE =
            "create table if not exists oauth_minted_token ("
                    + "tenant_id varchar(255) not null, "
                    + "client_key varchar(64) not null, "
                    + "registration_id varchar(64), "
                    + "client_version bigint not null, "
                    + "token_kind varchar(16) not null, "
                    + "token_hash varchar(64) not null, "
                    + "token_ciphertext text, "
                    + "secret_fingerprint varchar(128), "
                    + "revocation_url varchar(2048), "
                    + "client_id varchar(512), "
                    + "client_secret_ref varchar(512), "
                    + "auth_method varchar(32), "
                    + "status varchar(16) not null, "
                    + "revocation_status varchar(16) not null, "
                    + "revoke_reason varchar(32), "
                    + "attempts int not null, "
                    + "last_attempt_at timestamp, "
                    + "expires_at timestamp not null, "
                    + "created_at timestamp not null, "
                    + "revoked_at timestamp, "
                    + "primary key (tenant_id, client_key, "
                    + "token_hash))";

    static final String CREATE_MINTED_INDEX =
            "create index if not exists "
                    + "idx_oauth_minted_pending "
                    + "on oauth_minted_token "
                    + "(revocation_status, expires_at)";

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
        // (postgres profile, or no explicit setting) V43/V48
        // own the schema and this must not touch it.
        boolean flywayEnabled = environment.getProperty(
                "spring.flyway.enabled", Boolean.class, true);
        if (!flywayEnabled) {
            jdbc.execute(CREATE_TABLE);
            jdbc.execute(ADD_REVOCATION_URL);
            jdbc.execute(ADD_REGISTRATION_ID);
            jdbc.execute(CREATE_MINTED_TABLE);
            jdbc.execute(CREATE_MINTED_INDEX);
        }
    }
}
