package com.example.spike.sla.operationaltimeout.application;

import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Automatic operational-timeout scan (AG-1): timeout detection no
 * longer depends on an operator calling {@code POST /scan}. Every
 * pass scans each tenant that has a due row (retry promotion,
 * schedule-to-start, start-to-close, heartbeat), bounded per tenant
 * by the scan batch cap; concurrent passes/instances are safe
 * because each row transitions in its own transaction and raced
 * rows are skipped (see {@link OperationalTimeoutService#scan}).
 *
 * <p>Knobs: {@code sla.operational-timeout.scheduler-enabled}
 * (default true), {@code sla.operational-timeout.scan-ms} (default
 * 30000), {@code sla.operational-timeout.initial-delay-ms} (default
 * 30000, so boot/test contexts are not scanned immediately).
 */
@Component
public class OperationalTimeoutScheduler {

    private static final Logger LOG = LoggerFactory.getLogger(
            OperationalTimeoutScheduler.class);

    private final OperationalTimeoutService service;
    private final boolean enabled;

    public OperationalTimeoutScheduler(
            OperationalTimeoutService service,
            @Value("${sla.operational-timeout.scheduler-enabled:true}")
            boolean enabled) {
        this.service = service;
        this.enabled = enabled;
    }

    @Scheduled(
            fixedDelayString =
                    "${sla.operational-timeout.scan-ms:30000}",
            initialDelayString =
                    "${sla.operational-timeout.initial-delay-ms:30000}")
    public void scanDue() {
        if (!enabled) {
            return;
        }
        try {
            int transitions = service.scanAllTenants(Instant.now());
            if (transitions > 0) {
                LOG.info("Operational timeout auto-scan performed {} "
                        + "transition(s)", transitions);
            }
        } catch (RuntimeException e) {
            // A failed pass retries on the next tick; rows stay due.
            LOG.warn("Operational timeout auto-scan failed: {}",
                    e.getMessage());
        }
    }
}
