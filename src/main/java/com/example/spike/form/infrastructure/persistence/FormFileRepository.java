package com.example.spike.form.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface FormFileRepository extends JpaRepository<FormFileEntity, String> {
    Optional<FormFileEntity> findByFileIdAndTenantId(String fileId, String tenantId);

    /** Newest first; fileId breaks same-instant ties deterministically. */
    List<FormFileEntity> findByTenantIdOrderByCreatedAtDescFileIdDesc(String tenantId);
}
