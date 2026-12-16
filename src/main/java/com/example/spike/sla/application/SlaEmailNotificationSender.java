package com.example.spike.sla.application;

import java.util.List;

import com.example.spike.notification.application.NotificationService;
import com.example.spike.sla.domain.AuditEventTypes;
import com.example.spike.sla.infrastructure.persistence.SlaAuditEntity;
import com.example.spike.sla.infrastructure.persistence.SlaAuditRepository;
import org.springframework.stereotype.Component;

/**
 * SLA email action sender: enqueues into the platform notification queue
 * (source {@code sla}), which sends over the single SMTP configuration
 * ({@code spike.notification.mail.*}, {@code secret://} credentials) — the
 * same queue/sender Lifecycle automation and the API test-send use, so an
 * SLA mail is inspectable at {@code GET /api/notifications/emails} like any
 * other. The SLA audit records the honest outcome — EMAIL_SENT,
 * EMAIL_QUEUED (SMTP not configured; the queue row rests in QUEUED) or
 * EMAIL_FAILED — with the queue row id. The audit detail carries
 * recipients/subject and the send detail, never the body or any credential.
 * Subject/body arrive already rendered by the action executor and are
 * queued verbatim (no second template pass).
 */
@Component
public class SlaEmailNotificationSender implements SlaNotificationSender {

    private final NotificationService notificationService;
    private final SlaAuditRepository auditRepository;

    public SlaEmailNotificationSender(NotificationService notificationService,
                                      SlaAuditRepository auditRepository) {
        this.notificationService = notificationService;
        this.auditRepository = auditRepository;
    }

    @Override
    public void sendEmail(String tenantId, Long slaInstanceId, List<String> to, List<String> cc,
                          String subject, String body, String bodyType) {
        NotificationService.QueuedEmail queued = notificationService.enqueueRendered(
                tenantId, to, cc, subject, body, bodyType,
                NotificationService.SOURCE_SLA, null, null);
        String eventType = switch (queued.result().status()) {
            case SENT -> AuditEventTypes.EMAIL_SENT;
            case QUEUED_NOT_CONFIGURED -> AuditEventTypes.EMAIL_QUEUED;
            case FAILED -> AuditEventTypes.EMAIL_FAILED;
        };
        auditRepository.save(new SlaAuditEntity(tenantId, slaInstanceId, eventType, null,
                "to=" + to + " cc=" + cc + " subject=" + subject + " bodyType=" + bodyType
                        + " queueId=" + queued.entity().getId()
                        + " detail=" + queued.result().detail()));
    }
}
