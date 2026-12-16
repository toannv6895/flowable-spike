package com.example.spike.sla.application;

import java.util.List;

/**
 * Thin platform notification boundary for the SLA email action (PRD decision
 * 4: platform SMTP, not Service Registry). Implemented by
 * {@link SlaEmailNotificationSender} over the shared notification queue;
 * audits EMAIL_SENT / EMAIL_QUEUED (SMTP not configured) / EMAIL_FAILED.
 */
public interface SlaNotificationSender {

    void sendEmail(String tenantId, Long slaInstanceId, List<String> to, List<String> cc,
                   String subject, String body, String bodyType);
}
