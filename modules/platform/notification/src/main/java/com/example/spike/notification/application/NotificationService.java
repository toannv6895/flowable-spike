package com.example.spike.notification.application;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import com.example.spike.notification.domain.EmailMessage;
import com.example.spike.notification.domain.EmailSendResult;
import com.example.spike.notification.domain.EmailStatuses;
import com.example.spike.notification.domain.ErrorCodes;
import com.example.spike.notification.domain.NotificationDefaults;
import com.example.spike.notification.api.NotificationException;
import com.example.spike.notification.infrastructure.persistence.EmailQueueEntity;
import com.example.spike.notification.infrastructure.persistence.EmailQueueRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The one email queue for the platform: Lifecycle automation, the SLA email
 * action and the API test-send all land here first as a row, then go out
 * through the single SMTP {@link EmailSender}
 * ({@code spike.notification.mail.*}, credentials as {@code secret://}
 * references). Outcome mapping is honest: SENT marks the row SENT,
 * QUEUED_NOT_CONFIGURED (mail disabled, the default) leaves it resting in
 * QUEUED — visibly unsent, never silently dropped — and FAILED marks it
 * FAILED with the scrubbed error detail. Enqueue itself does not throw for
 * SMTP problems, so a case step or SLA action completing does not depend on
 * the mail server.
 */
@Service
public class NotificationService {

    /** API view of one queued email. */
    public record EmailView(Long id, String tenantId, String to, String cc,
                            String subject, String body, String bodyType,
                            String status, String error, String source,
                            String caseInstanceId, String processInstanceId,
                            String createdAt, String sentAt,
                            String notificationKey,
                            Integer notificationVersion, String taskId) {
    }

    /** Queue row plus the send outcome, for callers that audit it (SLA). */
    public record QueuedEmail(EmailQueueEntity entity, EmailSendResult result) {
    }

    public static final String SOURCE_API_TEST = "api-test";
    public static final String SOURCE_LIFECYCLE_AUTOMATION =
            "lifecycleAutomationTask";
    public static final String SOURCE_SLA = "sla";
    public static final String SOURCE_NOTIFICATION_MODEL =
            "notificationModel";

    private final EmailQueueRepository repository;
    private final NotificationTemplateRenderer templateRenderer;
    private final EmailSender emailSender;

    public NotificationService(EmailQueueRepository repository,
                               NotificationTemplateRenderer templateRenderer,
                               EmailSender emailSender) {
        this.repository = repository;
        this.templateRenderer = templateRenderer;
        this.emailSender = emailSender;
    }

    /**
     * Renders subject/body templates against the variables and enqueues.
     * The recipient must already be rendered by the caller when it comes
     * from a template, so a blank recipient fails before queueing.
     */
    @Transactional
    public EmailQueueEntity enqueue(String tenantId, String to,
                                    String subjectTemplate, String bodyTemplate,
                                    Map<String, Object> variables,
                                    String source, String caseInstanceId,
                                    String processInstanceId) {
        if (to == null || to.isBlank()) {
            throw new NotificationException(ErrorCodes.VALIDATION_FAILED, 400,
                    "Email recipient (to) is required");
        }
        String subject = templateRenderer.render(
                subjectTemplate == null ? "" : subjectTemplate, variables);
        String body = templateRenderer.render(
                bodyTemplate == null ? "" : bodyTemplate, variables);
        return enqueueRendered(tenantId, splitAddresses(to), List.of(),
                subject, body, null, source, caseInstanceId,
                processInstanceId).entity();
    }

    /**
     * Enqueues an already-rendered email (no template pass — the SLA action
     * renders against its own context, and a literal {@code ${...}} in its
     * body must survive). Blank recipients are dropped; with no recipient
     * left the row is still queued and the sender reports FAILED, so the
     * caller can audit it instead of the intent vanishing.
     */
    @Transactional
    public QueuedEmail enqueueRendered(String tenantId, List<String> to,
                                       List<String> cc, String subject,
                                       String body, String bodyType,
                                       String source, String caseInstanceId,
                                       String processInstanceId) {
        List<String> recipients = clean(to);
        List<String> copies = clean(cc);
        EmailQueueEntity entity = new EmailQueueEntity(
                tenantId == null || tenantId.isBlank()
                        ? NotificationDefaults.DEFAULT_TENANT : tenantId,
                String.join(",", recipients), String.join(",", copies),
                subject == null ? "" : subject, body == null ? "" : body,
                bodyType,
                source == null || source.isBlank() ? SOURCE_API_TEST : source,
                caseInstanceId, processInstanceId, Instant.now());
        entity = repository.save(entity);
        EmailSendResult result = emailSender.send(new EmailMessage(
                recipients, copies, entity.getSubject(), entity.getBody(),
                bodyType));
        switch (result.status()) {
            case SENT -> entity.markSent(Instant.now());
            case FAILED -> entity.markFailed(result.detail(), 1,
                    Instant.now().plusSeconds(30));
            case QUEUED_NOT_CONFIGURED -> {
                // rests in QUEUED; recovery worker drains it once
                // SMTP is enabled (L78), no manual retry needed
            }
        }
        return new QueuedEmail(repository.save(entity), result);
    }

    /**
     * Enqueue with the notification model reference stamped on the row
     * (key/version/task), so the queue traces back to the model.
     */
    @Transactional
    public QueuedEmail enqueueRendered(String tenantId, List<String> to,
                                       List<String> cc, String subject,
                                       String body, String bodyType,
                                       String source, String caseInstanceId,
                                       String processInstanceId,
                                       String notificationKey,
                                       Integer notificationVersion,
                                       String taskId) {
        QueuedEmail queued = enqueueRendered(tenantId, to, cc, subject,
                body, bodyType, source, caseInstanceId,
                processInstanceId);
        queued.entity().setNotificationRef(notificationKey,
                notificationVersion, taskId);
        return new QueuedEmail(repository.save(queued.entity()),
                queued.result());
    }

    /**
     * Manual retry of one resting (QUEUED) or FAILED row, tenant-scoped:
     * re-sends the stored recipients/subject/body through the same sender
     * and records the honest outcome on the same row. A SENT row is not
     * retryable (no silent duplicate mail); an id from another tenant is
     * indistinguishable from a missing one.
     */
    @Transactional
    public EmailQueueEntity retry(String tenantId, Long id) {
        EmailQueueEntity entity = repository.findByIdAndTenantId(id, tenantId)
                .orElseThrow(() -> new NotificationException(
                        ErrorCodes.EMAIL_NOT_FOUND, 404,
                        "Email not found"));
        if (EmailStatuses.SENT.equals(entity.getStatus())) {
            throw new NotificationException(ErrorCodes.EMAIL_NOT_RETRYABLE,
                    409, "Email was already sent");
        }
        EmailSendResult result = emailSender.send(new EmailMessage(
                splitAddresses(entity.getToAddresses()),
                splitAddresses(entity.getCcAddresses() == null
                        ? "" : entity.getCcAddresses()),
                entity.getSubject(), entity.getBody(),
                entity.getBodyType()));
        switch (result.status()) {
            case SENT -> entity.markSent(Instant.now());
            case FAILED -> entity.markFailed(result.detail());
            case QUEUED_NOT_CONFIGURED -> entity.markQueued();
        }
        return repository.save(entity);
    }

    /** Tenant-scoped queue listing, newest first, optionally filtered. */
    @Transactional(readOnly = true)
    public List<EmailView> list(String tenantId, String status,
                                String caseInstanceId, int limit) {
        List<EmailQueueEntity> rows;
        if (caseInstanceId != null && !caseInstanceId.isBlank()) {
            rows = repository.findByTenantIdAndCaseInstanceIdOrderByIdDesc(
                    tenantId, caseInstanceId);
        } else if (status != null && !status.isBlank()) {
            rows = repository.findByTenantIdAndStatusOrderByIdDesc(
                    tenantId, status.trim().toUpperCase());
        } else {
            rows = repository.findByTenantIdOrderByIdDesc(tenantId);
        }
        int capped = limit <= 0 ? 100 : Math.min(limit, 500);
        return rows.stream().limit(capped).map(NotificationService::view)
                .toList();
    }

    public static EmailView view(EmailQueueEntity entity) {
        return new EmailView(entity.getId(), entity.getTenantId(),
                entity.getToAddresses(), entity.getCcAddresses(),
                entity.getSubject(), entity.getBody(), entity.getBodyType(),
                entity.getStatus(), entity.getError(), entity.getSource(),
                entity.getCaseInstanceId(), entity.getProcessInstanceId(),
                entity.getCreatedAt() == null ? null
                        : entity.getCreatedAt().toString(),
                entity.getSentAt() == null ? null
                        : entity.getSentAt().toString(),
                entity.getNotificationKey(),
                entity.getNotificationVersion(), entity.getTaskId());
    }

    private static List<String> splitAddresses(String addresses) {
        return Arrays.stream(addresses.split("\\s*[,;]\\s*"))
                .filter(a -> !a.isBlank())
                .toList();
    }

    private static List<String> clean(List<String> addresses) {
        if (addresses == null) {
            return List.of();
        }
        return addresses.stream()
                .filter(a -> a != null && !a.isBlank())
                .map(String::trim)
                .toList();
    }
}
