package com.example.spike.audit.application;

import com.example.spike.kernel.concurrent.BoundedExecutors;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import jakarta.annotation.PreDestroy;
import com.example.spike.audit.infrastructure.AuditOutboxEntity;
import com.example.spike.audit.infrastructure.AuditOutboxRepository;
import com.example.spike.audit.infrastructure.QuickwitConstants;
import com.example.spike.audit.infrastructure.QuickwitProperties;

/**
 * Drains audit_outbox into Quickwit. One scheduled trigger hands off
 * to a single-thread executor (a slow ingest never blocks the
 * scheduler, and runs never overlap in-process); the conditional
 * claim update keeps multi-instance deployments safe anyway.
 *
 * <p>Delivery is at-least-once: a crash between ingest-commit and
 * mark-SENT re-sends the batch, so Quickwit may hold duplicates —
 * reads dedupe on event_id. Failures back off exponentially (cap
 * 5 min) and land in FAILED after maxAttempts; rebuild requeues them.
 */
@Component
public class AuditOutboxRelay {

    private static final Logger LOG =
            LoggerFactory.getLogger(AuditOutboxRelay.class);
    static final Duration STALE_SENDING = Duration.ofMinutes(5);
    static final long BACKOFF_BASE_SECONDS = 5;
    static final long BACKOFF_CAP_SECONDS = 300;

    private final QuickwitProperties properties;
    private final AuditOutboxRepository repository;
    private final QuickwitClient client;
    private final ExecutorService executor =
            BoundedExecutors.single("audit-outbox-relay", 1024);
    private final AtomicBoolean running = new AtomicBoolean();
    private volatile boolean indexEnsured;

    public AuditOutboxRelay(QuickwitProperties properties,
                            AuditOutboxRepository repository,
                            QuickwitClient client) {
        this.properties = properties;
        this.repository = repository;
        this.client = client;
    }

    @Scheduled(fixedDelayString =
            "${spike.audit.quickwit.relay-poll-ms:2000}")
    public void trigger() {
        if (!active() || !running.compareAndSet(false, true)) {
            return;
        }
        executor.execute(() -> {
            try {
                runOnce();
            } catch (RuntimeException e) {
                LOG.warn("Audit outbox relay run failed: {}", e.getMessage());
            } finally {
                running.set(false);
            }
        });
    }

    private boolean active() {
        return properties.isEnabled() && properties.isRelayEnabled();
    }

    /**
     * One relay pass: reclaim stale SENDING, claim a due batch,
     * ensure the index, ingest, mark SENT / reschedule with backoff,
     * purge old SENT rows. Also called directly by tests.
     *
     * @return number of rows marked SENT
     */
    public int runOnce() {
        if (!active()) {
            return 0;
        }
        Instant now = Instant.now();
        repository.reclaimStale(QuickwitConstants.PENDING,
                QuickwitConstants.SENDING, now.minus(STALE_SENDING), now);
        List<AuditOutboxEntity> claimed = claimBatch(now);
        int sent = 0;
        if (!claimed.isEmpty()) {
            sent = deliver(claimed);
        }
        cleanupSent(now);
        return sent;
    }

    private List<AuditOutboxEntity> claimBatch(Instant now) {
        List<AuditOutboxEntity> due =
                repository.findByStatusAndNextAttemptAtLessThanEqualOrderByIdAsc(
                        QuickwitConstants.PENDING, now,
                        PageRequest.of(0,
                                Math.max(1, properties.getBatchSize())));
        List<AuditOutboxEntity> claimed = new ArrayList<>();
        for (AuditOutboxEntity row : due) {
            if (repository.claim(row.getId(), QuickwitConstants.PENDING,
                    QuickwitConstants.SENDING, now) == 1) {
                claimed.add(row);
            }
        }
        return claimed;
    }

    private int deliver(List<AuditOutboxEntity> claimed) {
        try {
            if (!indexEnsured) {
                client.ensureIndex();
                indexEnsured = true;
            }
        } catch (RuntimeException e) {
            // Infrastructure down (index unreachable): whole batch
            // reschedules, this is not a poison row.
            indexEnsured = false;
            rescheduleAll(claimed, e);
            return 0;
        }
        String ndjson = claimed.stream()
                .map(AuditOutboxEntity::getPayloadJson)
                .collect(Collectors.joining("\n"));
        try {
            client.ingest(ndjson);
        } catch (RuntimeException batchFailure) {
            // Poison isolation (L78): one bad payload must not fail
            // the whole batch into FAILED. Bisect to per-row ingest;
            // good rows go SENT, only the poison row reschedules.
            return deliverPerRow(claimed, batchFailure);
        }
        List<Long> ids = claimed.stream()
                .map(AuditOutboxEntity::getId).toList();
        repository.markSent(ids, QuickwitConstants.SENT, Instant.now());
        return ids.size();
    }

    private int deliverPerRow(List<AuditOutboxEntity> claimed,
                              RuntimeException batchFailure) {
        List<Long> sentIds = new ArrayList<>();
        List<AuditOutboxEntity> failed = new ArrayList<>();
        for (AuditOutboxEntity row : claimed) {
            try {
                client.ingest(row.getPayloadJson());
                sentIds.add(row.getId());
            } catch (RuntimeException e) {
                failed.add(row);
            }
        }
        if (!sentIds.isEmpty()) {
            repository.markSent(sentIds, QuickwitConstants.SENT,
                    Instant.now());
        }
        if (!failed.isEmpty()) {
            rescheduleAll(failed, batchFailure);
        }
        LOG.warn("Audit outbox batch ingest failed; per-row isolation"
                + " sent {} of {}, {} rescheduled",
                sentIds.size(), claimed.size(), failed.size());
        return sentIds.size();
    }

    private void rescheduleAll(List<AuditOutboxEntity> claimed,
                               RuntimeException failure) {
        Instant now = Instant.now();
        String error = truncate(failure.getMessage());
        for (AuditOutboxEntity row : claimed) {
            int attempts = row.getAttempts() + 1;
            boolean exhausted = attempts >= properties.getMaxAttempts();
            repository.reschedule(row.getId(),
                    exhausted ? QuickwitConstants.FAILED
                            : QuickwitConstants.PENDING,
                    attempts,
                    now.plusSeconds(backoffSeconds(attempts)
                            + jitterSeconds(attempts)),
                    error, now);
        }
        LOG.warn("Audit outbox ingest failed for {} row(s), rescheduled: {}",
                claimed.size(), error);
    }

    private void cleanupSent(Instant now) {
        Instant cutoff = now.minus(Duration.ofDays(
                Math.max(0, properties.getSentRetentionDays())));
        List<Long> ids = repository.findSentIdsBefore(
                QuickwitConstants.SENT, cutoff,
                PageRequest.of(0, Math.max(1, properties.getBatchSize())));
        if (!ids.isEmpty()) {
            repository.deleteByIds(ids);
        }
    }

    /** Jitter 0..base seconds so relays do not retry in lockstep (L76). */
    static long jitterSeconds(int attempts) {
        return java.util.concurrent.ThreadLocalRandom.current()
                .nextLong(BACKOFF_BASE_SECONDS + 1);
    }

    /** 5s, 10s, 20s, ... capped at 5 minutes. */
    static long backoffSeconds(int attempts) {
        long seconds = BACKOFF_BASE_SECONDS << Math.min(attempts - 1, 10);
        return Math.min(seconds, BACKOFF_CAP_SECONDS);
    }

    private static String truncate(String message) {
        if (message == null) {
            return "unknown error";
        }
        return message.length() <= 2000 ? message
                : message.substring(0, 2000);
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
