package com.example.spike.identity.sync;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface IdentitySyncRunRepository
        extends JpaRepository<IdentitySyncRun, Long> {
    List<IdentitySyncRun> findTop20ByTenantIdOrderByIdDesc(String tenantId);
    Optional<IdentitySyncRun> findFirstByTenantIdOrderByIdDesc(String tenantId);
}
