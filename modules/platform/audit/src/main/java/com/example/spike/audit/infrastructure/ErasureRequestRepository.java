package com.example.spike.audit.infrastructure;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ErasureRequestRepository
        extends JpaRepository<ErasureRequestEntity, String> {

    List<ErasureRequestEntity> findByTenantIdOrderByRequestedAtDesc(
            String tenantId);
}
