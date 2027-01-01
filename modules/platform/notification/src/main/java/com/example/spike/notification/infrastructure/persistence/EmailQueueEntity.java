package com.example.spike.notification.infrastructure.persistence;

import java.time.Instant;

import com.example.spike.notification.domain.EmailStatuses;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

/**
 * One queued (and possibly sent) email. The row is the audit trail for the
 * Lifecycle send-email step, the SLA email action and the API test-send:
 * when SMTP is disabled (spike.notification.mail.enabled=false) the row
 * rests in QUEUED instead of the mail being dropped.
 */
@Entity
@Table(name = "notification_email_queue", indexes = {
        @Index(name = "idx_notif_email_tenant_status",
                columnList = "tenant_id,status,created_at"),
        @Index(name = "idx_notif_email_case", columnList = "case_instance_id")})
public class EmailQueueEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(name = "to_addresses", nullable = false, length = 2000)
    private String toAddresses;

    /** Comma-joined cc recipients; empty when none (SLA email action). */
    @Column(name = "cc_addresses", length = 2000)
    private String ccAddresses;

    @Column(nullable = false, length = 1000)
    private String subject;

    @Column(nullable = false, length = 100000)
    private String body;

    /** "html" renders as HTML, anything else (incl. null) plain text. */
    @Column(name = "body_type")
    private String bodyType;

    @Column(nullable = false)
    private String status;

    @Column(length = 2000)
    private String error;

    /** Where the mail came from, e.g. lifecycleAutomationTask or api-test. */
    @Column(nullable = false)
    private String source;

    @Column(name = "case_instance_id")
    private String caseInstanceId;

    @Column(name = "process_instance_id")
    private String processInstanceId;

    /** Notification model that produced this mail (đợt 2), if any. */
    @Column(name = "notification_key")
    private String notificationKey;

    @Column(name = "notification_version")
    private Integer notificationVersion;

    @Column(name = "task_id")
    private String taskId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "sent_at")
    private Instant sentAt;

    /** Automatic recovery attempts so far (L78); manual retry keeps it. */
    @Column(nullable = false)
    private int attempts;

    /** When the recovery worker may next attempt (or claim lease end). */
    @Column(name = "next_attempt_at")
    private Instant nextAttemptAt;

    protected EmailQueueEntity() {
    }

    public EmailQueueEntity(String tenantId, String toAddresses,
                            String ccAddresses, String subject, String body,
                            String bodyType, String source,
                            String caseInstanceId, String processInstanceId,
                            Instant createdAt) {
        this.tenantId = tenantId;
        this.toAddresses = toAddresses;
        this.ccAddresses = ccAddresses;
        this.subject = subject;
        this.body = body;
        this.bodyType = bodyType;
        this.status = EmailStatuses.QUEUED;
        this.source = source;
        this.caseInstanceId = caseInstanceId;
        this.processInstanceId = processInstanceId;
        this.createdAt = createdAt;
    }

    public void markSent(Instant sentAt) {
        this.status = EmailStatuses.SENT;
        this.sentAt = sentAt;
        this.error = null;
        this.nextAttemptAt = null;
    }

    /** Back to resting QUEUED (retry while SMTP is still unconfigured). */
    public void markQueued() {
        this.status = EmailStatuses.QUEUED;
        this.error = null;
    }

    public void markFailed(String error) {
        markFailed(error, this.attempts, this.nextAttemptAt);
    }

    /** FAILED with recovery bookkeeping (L78). */
    public void markFailed(String error, int attempts,
                           Instant nextAttemptAt) {
        this.status = EmailStatuses.FAILED;
        this.error = error == null ? null
                : error.substring(0, Math.min(error.length(), 2000));
        this.attempts = attempts;
        this.nextAttemptAt = nextAttemptAt;
    }

    public int getAttempts() { return attempts; }
    public Instant getNextAttemptAt() { return nextAttemptAt; }

    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public String getToAddresses() { return toAddresses; }
    public String getCcAddresses() { return ccAddresses; }
    public String getBodyType() { return bodyType; }
    public String getSubject() { return subject; }
    public String getBody() { return body; }
    public String getStatus() { return status; }
    public String getError() { return error; }
    public String getSource() { return source; }
    public String getCaseInstanceId() { return caseInstanceId; }
    public String getProcessInstanceId() { return processInstanceId; }
    public String getNotificationKey() { return notificationKey; }
    public Integer getNotificationVersion() {
        return notificationVersion;
    }
    public String getTaskId() { return taskId; }
    public void setNotificationRef(String key, Integer version,
                                   String taskId) {
        this.notificationKey = key;
        this.notificationVersion = version;
        this.taskId = taskId;
    }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getSentAt() { return sentAt; }
}
