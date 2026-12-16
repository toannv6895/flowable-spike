package com.example.spike.notification.application;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.example.spike.notification.domain.ErrorCodes;
import com.example.spike.notification.domain.NotificationDefaults;
import com.example.spike.notification.domain.NotificationException;
import com.example.spike.notification.infrastructure.persistence.EmailQueueEntity;
import com.example.spike.notification.infrastructure.persistence.EmailQueueRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Email queue: every send first lands as a row, then goes out over SMTP
 * when {@code spike.notification.smtp-enabled=true} and a JavaMailSender
 * bean exists (spring-boot-starter-mail creates one when
 * {@code spring.mail.host} is set). Otherwise the row rests in QUEUED —
 * visibly unsent, never silently dropped. A failed SMTP attempt marks the
 * row FAILED with the error; enqueue itself does not throw for SMTP
 * problems, so a case step completing does not depend on the mail server.
 */
@Service
public class NotificationService {

    /** API view of one queued email. */
    public record EmailView(Long id, String tenantId, String to, String subject,
                            String body, String status, String error,
                            String source, String caseInstanceId,
                            String processInstanceId, String createdAt,
                            String sentAt) {
    }

    public static final String SOURCE_API_TEST = "api-test";
    public static final String SOURCE_LIFECYCLE_AUTOMATION =
            "lifecycleAutomationTask";

    private final EmailQueueRepository repository;
    private final NotificationProperties properties;
    private final NotificationTemplateRenderer templateRenderer;
    private final ObjectProvider<JavaMailSender> mailSenderProvider;
    private final Environment environment;

    public NotificationService(EmailQueueRepository repository,
                               NotificationProperties properties,
                               NotificationTemplateRenderer templateRenderer,
                               ObjectProvider<JavaMailSender> mailSenderProvider,
                               Environment environment) {
        this.repository = repository;
        this.properties = properties;
        this.templateRenderer = templateRenderer;
        this.mailSenderProvider = mailSenderProvider;
        this.environment = environment;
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
        EmailQueueEntity entity = new EmailQueueEntity(
                tenantId == null || tenantId.isBlank()
                        ? NotificationDefaults.DEFAULT_TENANT : tenantId,
                to.trim(), subject, body,
                source == null || source.isBlank() ? SOURCE_API_TEST : source,
                caseInstanceId, processInstanceId, Instant.now());
        entity = repository.save(entity);
        attemptSend(entity);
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
                entity.getToAddresses(), entity.getSubject(), entity.getBody(),
                entity.getStatus(), entity.getError(), entity.getSource(),
                entity.getCaseInstanceId(), entity.getProcessInstanceId(),
                entity.getCreatedAt() == null ? null
                        : entity.getCreatedAt().toString(),
                entity.getSentAt() == null ? null
                        : entity.getSentAt().toString());
    }

    private void attemptSend(EmailQueueEntity entity) {
        if (!properties.isSmtpEnabled()) {
            return; // rests in QUEUED, by configuration
        }
        JavaMailSender sender = mailSenderProvider.getIfAvailable();
        if (sender == null) {
            return; // enabled but no spring.mail.host: still QUEUED
        }
        try {
            SimpleMailMessage message = new SimpleMailMessage();
            message.setFrom(fromAddress());
            message.setTo(entity.getToAddresses().split("\\s*[,;]\\s*"));
            message.setSubject(entity.getSubject());
            message.setText(entity.getBody());
            sender.send(message);
            entity.markSent(Instant.now());
        } catch (RuntimeException e) {
            entity.markFailed(e.getMessage());
        }
    }

    private String fromAddress() {
        if (properties.getFrom() != null && !properties.getFrom().isBlank()) {
            return properties.getFrom();
        }
        String mailUsername = environment.getProperty("spring.mail.username");
        return mailUsername == null || mailUsername.isBlank()
                ? NotificationDefaults.DEFAULT_FROM : mailUsername;
    }
}
