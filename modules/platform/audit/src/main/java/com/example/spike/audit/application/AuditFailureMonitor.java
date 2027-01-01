package com.example.spike.audit.application;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Audit write failure visibility (Robert L44). Audit writes stay
 * fail-open for the business action by design (a broken audit store
 * must not take the product down), but never silently: every failed
 * write increments this counter, logs at ERROR, and is exposed as
 * the {@code audit_write_failures_total} Prometheus counter by the
 * assembly module (ObservabilityConfig) with an alert rule in
 * infra/observability/rules.yml. Assurance lane: QA vote required
 * before this counts as closed.
 */
@Component
public class AuditFailureMonitor {

    private static final Logger LOG =
            LoggerFactory.getLogger(AuditFailureMonitor.class);

    private final AtomicLong failures = new AtomicLong();
    private final AtomicReference<Instant> lastFailureAt =
            new AtomicReference<>();
    private final AtomicReference<String> lastFailure =
            new AtomicReference<>();

    /** Record one failed audit write; returns the running total. */
    public long recordFailure(String stream, String detail,
                              RuntimeException error) {
        long total = failures.incrementAndGet();
        lastFailureAt.set(Instant.now());
        String message = stream + ": "
                + (error == null ? detail : error.getMessage());
        lastFailure.set(message);
        LOG.error("AUDIT WRITE FAILED stream={} detail={} total={}: {}",
                stream, detail, total,
                error == null ? "" : error.getMessage(), error);
        return total;
    }

    public long failures() {
        return failures.get();
    }

    public Instant lastFailureAt() {
        return lastFailureAt.get();
    }

    public String lastFailure() {
        return lastFailure.get();
    }
}
