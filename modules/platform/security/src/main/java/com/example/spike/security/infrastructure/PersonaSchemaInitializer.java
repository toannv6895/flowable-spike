package com.example.spike.security.infrastructure;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Tạo bảng persona khi Flyway không chạy (dev/default), theo mẫu
 * {@link RbacSchemaInitializer}: DDL là Flyway V68 dạng
 * idempotent, chỉ chạy khi {@code spring.flyway.enabled=false}.
 */
@Component
public class PersonaSchemaInitializer implements InitializingBean {

    static final String CREATE_PERSONA =
            "create table if not exists rbac_persona ("
                    + "tenant_id varchar(255) not null, "
                    + "persona_key varchar(64) not null, "
                    + "version int not null, "
                    + "content_hash varchar(64) not null, "
                    + "binding_json text not null, "
                    + "created_by varchar(255), "
                    + "updated_by varchar(255), "
                    + "created_at timestamp not null, "
                    + "updated_at timestamp not null, "
                    + "primary key (tenant_id, persona_key, "
                    + "version))";

    private final JdbcTemplate jdbc;
    private final Environment environment;

    public PersonaSchemaInitializer(JdbcTemplate jdbc,
                                    Environment environment) {
        this.jdbc = jdbc;
        this.environment = environment;
    }

    @Override
    public void afterPropertiesSet() {
        if (!Boolean.FALSE.equals(environment.getProperty(
                "spring.flyway.enabled", Boolean.class))) {
            return;
        }
        jdbc.execute(CREATE_PERSONA);
    }
}
