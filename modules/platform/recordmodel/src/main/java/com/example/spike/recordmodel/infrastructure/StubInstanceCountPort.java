package com.example.spike.recordmodel.infrastructure;

import com.example.spike.recordmodel.api.ErrorCodes;
import com.example.spike.recordmodel.api.InstanceCountPort;
import com.example.spike.recordmodel.api.RecordModelException;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Profile không phải PostgreSQL: không có bảng instance để đếm. */
@Component
@Profile("!postgres")
public class StubInstanceCountPort implements InstanceCountPort {

    @Override
    public long countInstances(String tenantId, String typeKey) {
        throw new RecordModelException(ErrorCodes.INSTANCE_COUNT_UNAVAILABLE, 503,
                "Chưa đếm được instance hiện có của loại bản ghi này "
                        + "(kho bản ghi cần PostgreSQL)");
    }
}
