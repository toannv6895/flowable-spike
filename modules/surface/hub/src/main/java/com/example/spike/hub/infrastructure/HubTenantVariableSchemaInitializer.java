package com.example.spike.hub.infrastructure;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Creates {@code hub_tenant_variable} where Flyway does not run
 * (dev/default profile), same pattern as the tenant secret store.
 * Under the postgres profile Flyway V48 owns the table and this
 * bean is a no-op, so it can never pre-create ahead of migration.
 */
@Component
public class HubTenantVariableSchemaInitializer
        implements InitializingBean {

    static final String CREATE_TABLE =
            "create table if not exists hub_tenant_variable ("
                    + "tenant_id varchar(255) not null, "
                    + "var_key varchar(100) not null, "
                    + "var_value text not null, "
                    + "sensitive boolean not null default false, "
                    + "updated_by varchar(255), "
                    + "updated_at timestamp(6) with time zone not null, "
                    + "primary key (tenant_id, var_key))";

    private final JdbcTemplate jdbc;
    private final Environment environment;

    public HubTenantVariableSchemaInitializer(JdbcTemplate jdbc,
                                              Environment environment) {
        this.jdbc = jdbc;
        this.environment = environment;
    }

    @Override
    public void afterPropertiesSet() {
        boolean flywayEnabled = environment.getProperty(
                "spring.flyway.enabled", Boolean.class, true);
        if (!flywayEnabled) {
            jdbc.execute(CREATE_TABLE);
        }
    }
}
