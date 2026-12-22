package com.example.spike.sla.multilevel.application;

import java.time.Instant;
import java.util.List;

import com.example.spike.sla.multilevel.domain.MlConstants;
import com.example.spike.sla.multilevel.persistence.MlClockEntity;
import com.example.spike.sla.multilevel.persistence.MlClockRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
 * <p>Defaults: first scan 5 minutes after boot (keeps short-lived
 * test contexts deterministic), then every minute, at most 200 due
 * clocks per scan. Tune with {@code sla.multilevel.*} properties;
 * set {@code sla.multilevel.scheduler-enabled=false} to disable.
 */
@Component
public class MlEscalationScheduler {

    private static final Logger LOG =
            LoggerFactory.getLogger(MlEscalationScheduler.class);
    private static final int BATCH_LIMIT = 200;

    private final MlClockRepository clocks;
    private final MlClockService clockService;
    private final boolean enabled;

    public MlEscalationScheduler(
            MlClockRepository clocks, MlClockService clockService,
            @Value("${sla.multilevel.scheduler-enabled:true}") boolean enabled) {
        this.clocks = clocks;
        this.clockService = clockService;
        this.enabled = enabled;
    }

    @Scheduled(initialDelayString = "${sla.multilevel.initial-delay-ms:300000}",
            fixedDelayString = "${sla.multilevel.poll-ms:60000}")
    public void scanDueClocks() {
        if (!enabled) {
            return;
        }
        scanAt(Instant.now());
    }

    /** One scan at an explicit instant (also the test entry point). */
    public int scanAt(Instant now) {
        return scanAt(null, now);
    }

    /** Tenant-scoped scan (null = all tenants). */
    public int scanAt(String tenantId, Instant now) {
        List<MlClockEntity> due = clocks.findDueForEscalation(
                MlConstants.ACTIVE_STATES, now, PageRequest.of(0, BATCH_LIMIT))
                .stream()
                .filter(c -> tenantId == null
                        || tenantId.equals(c.getTenantId()))
                .toList();
        int evaluated = 0;
        for (MlClockEntity clock : due) {
            try {
                clockService.evaluate(clock.getTenantId(), "system",
                        clock.getId(),
                        new com.example.spike.sla.multilevel.api.MlRequests
                                .Evaluate(now, null, null));
                evaluated++;
            } catch (RuntimeException e) {
                LOG.warn("Multilevel escalation scan failed clock={}: {}",
                        clock.getId(), e.getMessage());
            }
        }
        return evaluated;
    }
}
