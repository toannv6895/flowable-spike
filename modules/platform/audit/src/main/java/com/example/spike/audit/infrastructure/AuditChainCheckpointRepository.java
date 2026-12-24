package com.example.spike.audit.infrastructure;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

/** Retention-purge anchors, append-only. */
public interface AuditChainCheckpointRepository
        extends JpaRepository<AuditChainCheckpointEntity, Long> {

    Optional<AuditChainCheckpointEntity>
            findTopByTenantIdOrderByUpToSeqDesc(String tenantId);
}
