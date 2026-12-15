package com.example.spike.form.infrastructure.persistence;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface FormFileRepository extends JpaRepository<FormFileEntity, String> {
    Optional<FormFileEntity> findByFileIdAndTenantId(String fileId, String tenantId);
}
