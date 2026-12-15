package com.example.spike.form.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface FormDefinitionRepository extends JpaRepository<FormDefinitionEntity, Long> {
    Optional<FormDefinitionEntity> findFirstByTenantIdAndFormKeyOrderByVersionDesc(String tenantId, String formKey);

    Optional<FormDefinitionEntity> findByTenantIdAndFormKeyAndVersion(String tenantId, String formKey, int version);

    List<FormDefinitionEntity> findByTenantIdOrderByFormKeyAscVersionDesc(String tenantId);

    List<FormDefinitionEntity> findByTenantIdAndFormKeyOrderByVersionDesc(String tenantId, String formKey);

    void deleteByTenantIdAndFormKey(String tenantId, String formKey);
}
