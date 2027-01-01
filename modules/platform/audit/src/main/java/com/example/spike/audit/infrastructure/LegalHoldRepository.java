package com.example.spike.audit.infrastructure;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface LegalHoldRepository
        extends JpaRepository<LegalHoldEntity, String> {

    List<LegalHoldEntity> findByTenantIdAndReleasedAtIsNull(
            String tenantId);

    boolean existsByTenantIdAndReleasedAtIsNull(String tenantId);
}
