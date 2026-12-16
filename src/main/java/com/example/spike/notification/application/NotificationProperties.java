package com.example.spike.notification.application;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Notification configuration. Real SMTP sending needs both
 * {@code spike.notification.smtp-enabled=true} and a JavaMailSender bean
 * (created by spring-boot-starter-mail when {@code spring.mail.host} is
 * set); otherwise queued mail rests in QUEUED, visibly unsent.
 */
@Component
@ConfigurationProperties(prefix = "spike.notification")
public class NotificationProperties {

    private boolean smtpEnabled;
    private String from;
    /** Public base URL approval links are built on; blank = relative path. */
    private String approvalBaseUrl;

    public boolean isSmtpEnabled() { return smtpEnabled; }
    public void setSmtpEnabled(boolean smtpEnabled) {
        this.smtpEnabled = smtpEnabled;
    }

    public String getFrom() { return from; }
    public void setFrom(String from) { this.from = from; }

    public String getApprovalBaseUrl() { return approvalBaseUrl; }
    public void setApprovalBaseUrl(String approvalBaseUrl) {
        this.approvalBaseUrl = approvalBaseUrl;
    }
}
