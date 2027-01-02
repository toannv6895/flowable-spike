package com.example.spike.serviceregistry.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface JdbcProfileRepository
        extends JpaRepository<JdbcProfileEntity, Long> {

    Optional<JdbcProfileEntity> findByTenantIdAndProfileKey(
            String tenantId, String profileKey);

    List<JdbcProfileEntity> findByTenantIdOrderByProfileKeyAsc(
            String tenantId);

    void deleteByTenantIdAndProfileKey(String tenantId,
                                       String profileKey);
}
