package com.example.spike.recordmodel.infrastructure;

import com.example.spike.recordmodel.api.ErrorCodes;
import com.example.spike.recordmodel.api.InstanceCountPort;
import com.example.spike.recordmodel.api.RecordModelException;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Đếm instance trực tiếp trên bảng {@code record_instance} (Flyway
 * V32), gồm cả bản ghi đã xoá mềm. Bảng chưa có/không truy vấn được
 * thì báo không đếm được để publish breaking bị từ chối fail-closed,
 * không bao giờ trả 0 khi không biết.
 */
@Component
@Profile("postgres")
public class JdbcInstanceCountPort implements InstanceCountPort {

    private final JdbcTemplate jdbc;

    public JdbcInstanceCountPort(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public long countInstances(String tenantId, String typeKey) {
        try {
            Long count = jdbc.queryForObject(
                    "select count(*) from record_instance "
                            + "where tenant_id = ? and type_key = ?",
                    Long.class, tenantId, typeKey);
            if (count == null) {
                throw unavailable();
            }
            return count;
        } catch (DataAccessException e) {
            throw unavailable();
        }
    }

    private RecordModelException unavailable() {
        return new RecordModelException(ErrorCodes.INSTANCE_COUNT_UNAVAILABLE, 503,
                "Chưa đếm được instance hiện có của loại bản ghi này");
    }
}
