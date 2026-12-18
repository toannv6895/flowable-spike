package com.example.spike.search.infrastructure.persistence;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SearchRebuildJobRepository
        extends JpaRepository<SearchRebuildJobEntity, String> {

    Optional<SearchRebuildJobEntity> findByIdAndTenantId(String id,
                                                         String tenantId);

    Optional<SearchRebuildJobEntity>
            findFirstByTenantIdOrderByStartedAtDesc(String tenantId);
}
