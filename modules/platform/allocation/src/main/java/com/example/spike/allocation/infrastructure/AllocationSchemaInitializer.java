package com.example.spike.allocation.infrastructure;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Tạo bảng allocation khi Flyway không chạy (dev/default), cùng mẫu
 * RBAC: profile postgres để Flyway V68 sở hữu schema.
 */
@Component
class AllocationSchemaInitializer implements InitializingBean {

    private final JdbcTemplate jdbc;
    private final Environment environment;

    AllocationSchemaInitializer(JdbcTemplate jdbc,
                                Environment environment) {
        this.jdbc = jdbc;
        this.environment = environment;
    }

    @Override
    public void afterPropertiesSet() {
        if (environment.getProperty("spring.flyway.enabled",
                Boolean.class, false)) {
            return;
        }
        for (String ddl : AllocationSchema.DDL) {
            jdbc.execute(ddl);
        }
    }
}
