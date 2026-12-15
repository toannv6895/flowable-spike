package com.example.spike.sla.application;

import java.util.List;

/**
 * Thin platform notification boundary for the SLA email action (PRD decision
 * 4: platform SMTP, not Service Registry). The default implementation only
 * records the intent in the SLA audit log until SMTP is configured.
 */
public interface SlaNotificationSender {

    void sendEmail(String tenantId, Long slaInstanceId, List<String> to, List<String> cc,
                   String subject, String body, String bodyType);
}
