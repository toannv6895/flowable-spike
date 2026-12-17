package com.example.spike.platform.audit;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface UnifiedAuditRepository
        extends JpaRepository<UnifiedAuditEntity, Long>,
        JpaSpecificationExecutor<UnifiedAuditEntity> {
}
