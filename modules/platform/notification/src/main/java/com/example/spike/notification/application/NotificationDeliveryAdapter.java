package com.example.spike.notification.application;

import java.util.List;

import com.example.spike.notification.api.NotificationDelivery;
import org.springframework.stereotype.Service;

/**
 * NotificationDelivery over the queue service; no transaction
 * annotation of its own (the delegate's attributes apply, step 6c).
 */
@Service
public class NotificationDeliveryAdapter
        implements NotificationDelivery {

    private final NotificationService notifications;

    public NotificationDeliveryAdapter(
            NotificationService notifications) {
        this.notifications = notifications;
    }

    @Override
    public QueuedEmail enqueueRendered(String tenantId,
                                       List<String> to,
                                       List<String> cc,
                                       String subject, String body,
                                       String bodyType, String source,
                                       String caseInstanceId,
                                       String processInstanceId) {
        return map(notifications.enqueueRendered(tenantId, to, cc,
                subject, body, bodyType, source, caseInstanceId,
                processInstanceId));
    }

    @Override
    public QueuedEmail enqueueRendered(String tenantId,
                                       List<String> to,
                                       List<String> cc,
                                       String subject, String body,
                                       String bodyType, String source,
                                       String caseInstanceId,
                                       String processInstanceId,
                                       String notificationKey,
                                       Integer notificationVersion,
                                       String taskId) {
        return map(notifications.enqueueRendered(tenantId, to, cc,
                subject, body, bodyType, source, caseInstanceId,
                processInstanceId, notificationKey,
                notificationVersion, taskId));
    }

    private QueuedEmail map(NotificationService.QueuedEmail queued) {
        return new QueuedEmail(queued.entity().getId(),
                Status.valueOf(queued.result().status().name()),
                queued.result().detail());
    }
}
