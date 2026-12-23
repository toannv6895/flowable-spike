package com.example.spike.identity.sync;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface IdentitySyncStateRepository
        extends JpaRepository<IdentitySyncState, Long> {
    Optional<IdentitySyncState> findByTenantIdAndSource(
            String tenantId, String source);
}
