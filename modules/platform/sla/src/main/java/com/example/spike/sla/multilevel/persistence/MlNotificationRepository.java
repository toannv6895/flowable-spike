package com.example.spike.sla.multilevel.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

public interface MlNotificationRepository extends JpaRepository<MlNotificationEntity, Long> {
    boolean existsByTenantIdAndSubjectIdAndLevelAndScopeKeyAndMilestoneAndRecipientAndWindowKey(
            String tenantId, String subjectId, String level, String scopeKey,
            String milestone, String recipient, String windowKey);
}
