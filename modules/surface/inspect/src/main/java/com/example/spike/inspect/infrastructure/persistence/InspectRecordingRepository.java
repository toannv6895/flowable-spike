package com.example.spike.inspect.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface InspectRecordingRepository
        extends JpaRepository<InspectRecordingEntity, String> {

    List<InspectRecordingEntity>
            findByTenantIdOrderByCreatedAtDesc(String tenantId);

    Optional<InspectRecordingEntity> findByIdAndTenantId(
            String id, String tenantId);

    Optional<InspectRecordingEntity>
            findByTenantIdAndTypeAndInstanceIdAndStatus(
                    String tenantId, String type, String instanceId,
                    String status);
}
