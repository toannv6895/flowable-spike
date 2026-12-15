package com.example.spike.sla.application;

import java.util.List;

import com.example.spike.sla.domain.AuditEventTypes;
import com.example.spike.sla.infrastructure.persistence.SlaAuditEntity;
import com.example.spike.sla.infrastructure.persistence.SlaAuditRepository;
import org.springframework.stereotype.Component;

/**
 * Default notification sender: no SMTP dependency in this build, so the email
 * intent is written to the SLA audit log as EMAIL_QUEUED instead of being
 * silently dropped. Replace with an SMTP-backed bean when platform mail is
 * configured.
 */
@Component
public class AuditNotificationSender implements SlaNotificationSender {

    private final SlaAuditRepository auditRepository;

    public AuditNotificationSender(SlaAuditRepository auditRepository) {
        this.auditRepository = auditRepository;
    }

    @Override
    public void sendEmail(String tenantId, Long slaInstanceId, List<String> to, List<String> cc,
                          String subject, String body, String bodyType) {
        auditRepository.save(new SlaAuditEntity(tenantId, slaInstanceId, AuditEventTypes.EMAIL_QUEUED,
                null, "to=" + to + " cc=" + cc + " subject=" + subject + " bodyType=" + bodyType));
    }
}
