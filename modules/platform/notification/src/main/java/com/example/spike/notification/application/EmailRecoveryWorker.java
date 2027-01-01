package com.example.spike.notification.application;

import com.example.spike.kernel.concurrent.BackoffPolicy;
import com.example.spike.notification.domain.EmailMessage;
import com.example.spike.notification.domain.EmailSendResult;
import com.example.spike.notification.domain.EmailStatuses;
import com.example.spike.notification.infrastructure.persistence.EmailQueueEntity;
import com.example.spike.notification.infrastructure.persistence.EmailQueueRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Automatic email recovery (Robert L78): before this worker a FAILED
 * row was terminal and a QUEUED row (SMTP disabled at enqueue time)
 * rested forever — both needed a human to call the manual retry
 * endpoint. Now due QUEUED/FAILED rows are re-sent automatically
 * with exponential backoff + full jitter (L76) up to
 * {@code spike.notification.recovery.max-attempts}; a poison row
 * (permanently bad recipient/config) exhausts its attempts and
 * stays FAILED without blocking later rows (per-row isolation).
 * While mail is disabled the worker is a no-op and burns no
 * attempts, so enabling SMTP later drains the resting queue.
 *
 * <p>Claiming: a row is claimed by a conditional update to SENDING
 * with a lease in next_attempt_at; a crashed sender's row becomes
 * due again after the lease and is reclaimed. Delivery is
 * at-least-once across a crash between SMTP accept and mark-SENT.
 */
@Component
public class EmailRecoveryWorker {

    private static final Logger LOG =
            LoggerFactory.getLogger(EmailRecoveryWorker.class);
    static final Duration CLAIM_LEASE = Duration.ofMinutes(5);

    private final EmailQueueRepository repository;
    private final EmailSender emailSender;
    private final NotificationProperties properties;
    private final int batchSize;
    private final int maxAttempts;
    private final BackoffPolicy backoff = new BackoffPolicy(
            Duration.ofSeconds(30), Duration.ofHours(1));
    private final AtomicBoolean running = new AtomicBoolean();

    public EmailRecoveryWorker(
            EmailQueueRepository repository,
            EmailSender emailSender,
            NotificationProperties properties,
            @Value("${spike.notification.recovery.batch-size:50}")
            int batchSize,
            @Value("${spike.notification.recovery.max-attempts:5}")
            int maxAttempts) {
        this.repository = repository;
        this.emailSender = emailSender;
        this.properties = properties;
        this.batchSize = Math.max(1, batchSize);
        this.maxAttempts = Math.max(1, maxAttempts);
    }

    @Scheduled(fixedDelayString =
            "${spike.notification.recovery.poll-ms:30000}")
    public void trigger() {
        if (!properties.getMail().isEnabled()
                || !running.compareAndSet(false, true)) {
            return;
        }
        try {
            runOnce();
        } catch (RuntimeException e) {
            LOG.warn("Email recovery run failed: {}", e.getMessage());
        } finally {
            running.set(false);
        }
    }

    /**
     * One recovery pass. Also called directly by tests.
     *
     * @return number of rows marked SENT in this pass
     */
    @Transactional
    public int runOnce() {
        if (!properties.getMail().isEnabled()) {
            return 0;
        }
        Instant now = Instant.now();
        List<EmailQueueEntity> due = repository.findDueForRecovery(
                List.of(EmailStatuses.QUEUED, EmailStatuses.FAILED,
                        EmailStatuses.SENDING),
                now, maxAttempts, PageRequest.of(0, batchSize));
        int sent = 0;
        for (EmailQueueEntity row : due) {
            if (repository.claimForRecovery(row.getId(),
                    row.getStatus(), EmailStatuses.SENDING,
                    now.plus(CLAIM_LEASE)) != 1) {
                continue;
            }
            try {
                if (attempt(row)) {
                    sent++;
                }
            } catch (RuntimeException e) {
                // Poison isolation: one bad row never blocks the batch.
                recordFailure(row, e.getMessage());
            }
        }
        return sent;
    }

    private boolean attempt(EmailQueueEntity row) {
        EmailSendResult result = emailSender.send(new EmailMessage(
                split(row.getToAddresses()),
                split(row.getCcAddresses() == null
                        ? "" : row.getCcAddresses()),
                row.getSubject(), row.getBody(), row.getBodyType()));
        switch (result.status()) {
            case SENT -> {
                row.markSent(Instant.now());
                repository.save(row);
                return true;
            }
            case FAILED -> recordFailure(row, result.detail());
            case QUEUED_NOT_CONFIGURED -> {
                row.markQueued();
                repository.save(row);
            }
        }
        return false;
    }

    private void recordFailure(EmailQueueEntity row, String detail) {
        int attempts = row.getAttempts() + 1;
        Instant next = attempts >= maxAttempts ? null
                : Instant.now().plus(backoff.delay(attempts));
        row.markFailed(detail, attempts, next);
        repository.save(row);
        LOG.warn("Email {} recovery attempt {} failed{}: {}",
                row.getId(), attempts,
                next == null ? " (exhausted, stays FAILED)" : "",
                detail);
    }

    private static List<String> split(String addresses) {
        return Arrays.stream(addresses.split("\\s*[,;]\\s*"))
                .filter(a -> !a.isBlank())
                .toList();
    }
}
