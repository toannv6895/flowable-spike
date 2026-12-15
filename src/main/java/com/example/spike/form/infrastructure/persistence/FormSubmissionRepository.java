package com.example.spike.form.infrastructure.persistence;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface FormSubmissionRepository extends JpaRepository<FormSubmissionEntity, Long> {
    List<FormSubmissionEntity> findByTenantIdAndFormKeyOrderByIdDesc(String tenantId, String formKey);
}
