package com.example.spike.audit.infrastructure;

import org.springframework.data.jpa.repository.JpaRepository;

/** Chain-head rows; the write path locks via native SQL. */
public interface AuditChainHeadRepository
        extends JpaRepository<AuditChainHeadEntity, String> {
}
