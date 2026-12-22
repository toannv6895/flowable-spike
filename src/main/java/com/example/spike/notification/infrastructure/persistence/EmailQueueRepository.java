package com.example.spike.notification.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface EmailQueueRepository extends JpaRepository<EmailQueueEntity, Long> {

    Optional<EmailQueueEntity> findByIdAndTenantId(Long id, String tenantId);

    List<EmailQueueEntity> findByTenantIdOrderByIdDesc(String tenantId);

    List<EmailQueueEntity> findByTenantIdAndStatusOrderByIdDesc(
            String tenantId, String status);

    List<EmailQueueEntity> findByTenantIdAndCaseInstanceIdOrderByIdDesc(
            String tenantId, String caseInstanceId);
}
