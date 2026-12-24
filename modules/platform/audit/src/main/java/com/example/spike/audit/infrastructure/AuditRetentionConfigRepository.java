package com.example.spike.audit.infrastructure;

import org.springframework.data.jpa.repository.JpaRepository;

/** Per-tenant retention overrides. */
public interface AuditRetentionConfigRepository
        extends JpaRepository<AuditRetentionConfigEntity, String> {
}
