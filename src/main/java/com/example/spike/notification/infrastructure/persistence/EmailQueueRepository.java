package com.example.spike.notification.infrastructure.persistence;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface EmailQueueRepository extends JpaRepository<EmailQueueEntity, Long> {

    List<EmailQueueEntity> findByTenantIdOrderByIdDesc(String tenantId);

    List<EmailQueueEntity> findByTenantIdAndStatusOrderByIdDesc(
            String tenantId, String status);

    List<EmailQueueEntity> findByTenantIdAndCaseInstanceIdOrderByIdDesc(
            String tenantId, String caseInstanceId);
}
