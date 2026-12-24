package com.example.spike.sla.multilevel.application;

import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.example.spike.sla.api.MlConstants;
import com.example.spike.sla.application.SlaClockConfig;
import com.example.spike.sla.multilevel.api.MlRequests;
import com.example.spike.sla.multilevel.persistence.MlClockEntity;
import com.example.spike.sla.multilevel.persistence.MlClockRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Background escalation scan (AG-1): active clocks whose Goal /
 * Deadline / Regulator milestone is due are evaluated by the system
 * without anyone calling the evaluate API. Each clock is evaluated
 * in its own transaction (via {@link MlClockService#evaluate}); a
 * failure on one clock never blocks the rest, and the notification
 * dedupe ledger + one-time urgency boost make re-scans idempotent.
 * PAUSED clocks are scanned too — only their regulator milestone can
 * fire while paused.
 *
 * <p>Fairness and multi-node safety (S4): a due clock stays due
 * until it closes, so selection must rotate. The due query orders
 * by last scan attempt (never-scanned first) and filters tenant in
 * SQL before the batch limit; each clock is claimed with a
 * conditional-update lease before evaluation (exactly one node
 * evaluates it; an expired lease is reclaimable); one scan loops
 * over batches until the due set is exhausted or its budget
 * (clock count / wall time) is spent, so the batch size is a page
 * size, not a system-wide ceiling. A clock whose evaluation fails
 * still gets its scan stamp and goes to the back of the queue.
 *
 * <p>Defaults: first scan 5 minutes after boot (keeps short-lived
 * test contexts deterministic), then every minute. Tune with
 * {@code sla.multilevel.*} properties; set
 * {@code sla.multilevel.scheduler-enabled=false} to disable.
 */
@Component
public class MlEscalationScheduler {

    private static final Logger LOG =
            LoggerFactory.getLogger(MlEscalationScheduler.class);

    private final MlClockRepository clocks;
    private final MlClockService clockService;
    private final java.time.Clock wallClock;
    private final boolean enabled;
    private final int batchSize;
    private final int maxPerScan;
    private final Duration claimLease;
    private final long maxScanMillis;

    public MlEscalationScheduler(
            MlClockRepository clocks, MlClockService clockService,
            @Qualifier(SlaClockConfig.BEAN_NAME) java.time.Clock wallClock,
            @Value("${sla.multilevel.scheduler-enabled:true}") boolean enabled,
            @Value("${sla.multilevel.batch-size:200}") int batchSize,
            @Value("${sla.multilevel.max-per-scan:2000}") int maxPerScan,
            @Value("${sla.multilevel.claim-lease-seconds:120}")
            long claimLeaseSeconds,
            @Value("${sla.multilevel.max-scan-ms:50000}") long maxScanMillis) {
        this.clocks = clocks;
        this.clockService = clockService;
        this.wallClock = wallClock;
        this.enabled = enabled;
        this.batchSize = Math.max(1, batchSize);
        this.maxPerScan = Math.max(1, maxPerScan);
        this.claimLease = Duration.ofSeconds(Math.max(1, claimLeaseSeconds));
        this.maxScanMillis = Math.max(1, maxScanMillis);
    }

    @Scheduled(initialDelayString = "${sla.multilevel.initial-delay-ms:300000}",
            fixedDelayString = "${sla.multilevel.poll-ms:60000}")
    public void scanDueClocks() {
        if (!enabled) {
            return;
        }
        scanAt(wallClock.instant());
    }

    /** One scan at an explicit instant (also the test entry point). */
    public int scanAt(Instant now) {
        return scanAt(null, now);
    }

    /**
     * Tenant-scoped scan (null = all tenants). Returns how many
     * clocks were evaluated successfully. Each due clock is
     * attempted at most once per scan; clocks beyond the budget
     * keep their older scan stamp and go first next scan.
     */
    public int scanAt(String tenantId, Instant now) {
        long startedNanos = System.nanoTime();
        Set<Long> attempted = new HashSet<>();
        int evaluated = 0;
        while (attempted.size() < maxPerScan
                && elapsedMillis(startedNanos) < maxScanMillis) {
            int pageSize = Math.min(batchSize, maxPerScan - attempted.size());
            List<MlClockEntity> due = clocks.findDueForEscalation(
                    MlConstants.ACTIVE_STATES, tenantId, now,
                    PageRequest.of(0, pageSize));
            boolean progressed = false;
            for (MlClockEntity clock : due) {
                if (!attempted.add(clock.getId())) {
                    // Already attempted in this scan; it stays due,
                    // so without this guard the loop would re-pick
                    // the same clocks until the budget ran out.
                    continue;
                }
                progressed = true;
                if (evaluateClaimed(clock, now)) {
                    evaluated++;
                }
                if (attempted.size() >= maxPerScan
                        || elapsedMillis(startedNanos) >= maxScanMillis) {
                    break;
                }
            }
            if (!progressed) {
                break;
            }
        }
        return evaluated;
    }

    /**
     * Claim, evaluate, release. Losing the claim (another node got
     * there first) is a quiet skip, not an error. The release runs
     * even when evaluation throws, stamping the scan time so a
     * repeatedly failing clock rotates to the back of the queue
     * instead of starving the clocks behind it.
     */
    private boolean evaluateClaimed(MlClockEntity clock, Instant now) {
        Instant leaseUntil = now.plus(claimLease);
        if (clocks.claimEscalation(clock.getId(), now, leaseUntil) != 1) {
            return false;
        }
        try {
            clockService.evaluate(clock.getTenantId(), "system",
                    clock.getId(), new MlRequests.Evaluate(now, null, null));
            return true;
        } catch (RuntimeException e) {
            LOG.warn("Multilevel escalation scan failed clock={}: {}",
                    clock.getId(), e.getMessage());
            return false;
        } finally {
            try {
                clocks.releaseEscalation(clock.getId(), now, leaseUntil);
            } catch (RuntimeException e) {
                // Lease expiry is the backstop: the clock becomes
                // claimable again on its own.
                LOG.warn("Multilevel escalation claim release failed "
                        + "clock={}: {}", clock.getId(), e.getMessage());
            }
        }
    }

    private long elapsedMillis(long startedNanos) {
        return (System.nanoTime() - startedNanos) / 1_000_000;
    }
}
