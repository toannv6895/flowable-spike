package com.example.spike.form.infrastructure.persistence;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface FormSubmissionRepository extends JpaRepository<FormSubmissionEntity, Long> {
    List<FormSubmissionEntity> findByTenantIdAndFormKeyOrderByIdDesc(String tenantId, String formKey);

    /** L58 replay lookup: one submission per tenant+form+actor+key. */
    java.util.Optional<FormSubmissionEntity>
            findFirstByTenantIdAndFormKeyAndActorAndIdempotencyKeyOrderByIdDesc(
                    String tenantId, String formKey, String actor,
                    String idempotencyKey);

    // Robert L72: bounded audit-list read (latest first).
    List<FormSubmissionEntity> findByTenantIdAndFormKeyOrderByIdDesc(
            String tenantId, String formKey,
            org.springframework.data.domain.Pageable pageable);

    /** Lần nộp gần nhất cùng scope: bản đã lưu cho append-only/stamp. */
    java.util.Optional<FormSubmissionEntity>
            findFirstByTenantIdAndFormKeyAndScopeTypeAndScopeIdOrderByIdDesc(
                    String tenantId, String formKey, String scopeType,
                    String scopeId);
}
