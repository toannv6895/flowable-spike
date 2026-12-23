package com.example.spike.history.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface HistoryLevelConfigRepository
        extends JpaRepository<HistoryLevelConfigEntity, String> {
    Optional<HistoryLevelConfigEntity> findByTenantIdAndModelTypeAndModelKey(
            String tenantId, String modelType, String modelKey);

    List<HistoryLevelConfigEntity>
            findByTenantIdOrderByModelTypeAscModelKeyAsc(String tenantId);
}
