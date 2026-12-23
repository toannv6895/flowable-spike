package com.example.spike.notification.infrastructure.persistence;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface NotificationDefinitionRepository
        extends JpaRepository<NotificationDefinitionEntity, String> {

    List<NotificationDefinitionEntity>
            findByTenantIdOrderByNameAsc(String tenantId);

    List<NotificationDefinitionEntity>
            findByTenantIdAndNotificationKeyOrderByVersionDesc(
                    String tenantId, String notificationKey);

    boolean existsByTenantIdAndNotificationKey(String tenantId,
                                            String notificationKey);
}
