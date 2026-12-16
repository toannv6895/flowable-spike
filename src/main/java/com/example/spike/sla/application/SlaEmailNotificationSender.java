package com.example.spike.sla.application;

import java.util.List;

import com.example.spike.notification.EmailMessage;
import com.example.spike.notification.EmailSender;
import com.example.spike.notification.EmailSendResult;
import com.example.spike.sla.domain.AuditEventTypes;
import com.example.spike.sla.infrastructure.persistence.SlaAuditEntity;
import com.example.spike.sla.infrastructure.persistence.SlaAuditRepository;
import org.springframework.stereotype.Component;

/**
 * SLA email action sender: delegates to the platform notification module
 * (real SMTP when {@code spike.notification.mail.enabled=true}) and audits
 * the honest outcome — EMAIL_SENT, EMAIL_QUEUED (SMTP not configured) or
 * EMAIL_FAILED. The audit detail carries recipients/subject and the send
 * detail, never the body or any credential.
 */
@Component
public class SlaEmailNotificationSender implements SlaNotificationSender {

    private final EmailSender emailSender;
    private final SlaAuditRepository auditRepository;

    public SlaEmailNotificationSender(EmailSender emailSender,
                                      SlaAuditRepository auditRepository) {
        this.emailSender = emailSender;
        this.auditRepository = auditRepository;
    }

    @Override
    public void sendEmail(String tenantId, Long slaInstanceId, List<String> to, List<String> cc,
                          String subject, String body, String bodyType) {
        EmailSendResult result = emailSender.send(new EmailMessage(to, cc, subject, body, bodyType));
        String eventType = switch (result.status()) {
            case SENT -> AuditEventTypes.EMAIL_SENT;
            case QUEUED_NOT_CONFIGURED -> AuditEventTypes.EMAIL_QUEUED;
            case FAILED -> AuditEventTypes.EMAIL_FAILED;
        };
        auditRepository.save(new SlaAuditEntity(tenantId, slaInstanceId, eventType, null,
                "to=" + to + " cc=" + cc + " subject=" + subject + " bodyType=" + bodyType
                        + " detail=" + result.detail()));
    }
}
