package com.example.spike.notification.api;

import java.util.List;

/**
 * Rendered-email delivery into the shared notification queue
 * (step 6c, DL-6-9). The caller is responsible for gating
 * permission and tenant; the queue row and send outcome are the
 * same ones the notification API exposes. Consumer modules are
 * allowlisted in ArchitectureRatchetTest (comments, sla;
 * identity goes through its own DeprovisionNotificationPort
 * since step 8a).
 */
public interface NotificationDelivery {

    String SOURCE_SLA = "sla";

    enum Status {
        SENT, QUEUED_NOT_CONFIGURED, FAILED
    }

    /** Queued row id plus the honest send outcome. */
    record QueuedEmail(Long queueId, Status status, String detail) {
    }

    QueuedEmail enqueueRendered(String tenantId, List<String> to,
                                List<String> cc, String subject,
                                String body, String bodyType,
                                String source, String caseInstanceId,
                                String processInstanceId);

    /** As above, stamping the notification model reference. */
    QueuedEmail enqueueRendered(String tenantId, List<String> to,
                                List<String> cc, String subject,
                                String body, String bodyType,
                                String source, String caseInstanceId,
                                String processInstanceId,
                                String notificationKey,
                                Integer notificationVersion,
                                String taskId);
}
