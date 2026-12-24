package com.example.spike.sla.shadow;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import com.example.spike.sla.domain.HolidayCalendar;
import com.example.spike.sla.domain.WorkingSchedule;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Shadow differential observer: on every live resume (either core),
 * when the gate allows the tenant, recompute the due instant under
 * BOTH semantics from the same inputs and record the divergence.
 *
 * <p>Shadow never mutates state, never throws into the caller and
 * never changes the production outcome: a shadow failure is counted
 * and logged, the live resume proceeds exactly as before. Metrics
 * are in-memory counters (reset on restart) plus one structured log
 * line per observation; the corpus runner gives the deterministic
 * offline picture, live shadow gives the production-traffic one.
 */
@Service
public class ShadowDifferentialService {

    private static final Logger LOG =
            LoggerFactory.getLogger(ShadowDifferentialService.class);

    private final SlaShadowGate gate;
    private final ClockCoreSemantics semantics;

    private final AtomicLong observations = new AtomicLong();
    private final AtomicLong errors = new AtomicLong();
    private final AtomicLong sumAbsDeltaSeconds = new AtomicLong();
    private final AtomicLong maxAbsDeltaSeconds = new AtomicLong();
    private final Map<String, AtomicLong> byCategory =
            new ConcurrentHashMap<>();

    public ShadowDifferentialService(SlaShadowGate gate,
                                     ClockCoreSemantics semantics) {
        this.gate = gate;
        this.semantics = semantics;
    }

    /**
     * One differential outcome. Deltas are ML due minus classic due,
     * in wall seconds and in working seconds: the classic +1s
     * rounding can spill over a working-interval boundary and look
     * like hours of wall divergence while being one working second.
     */
    public record Divergence(String category, long deltaSeconds,
                             long deltaBusinessSeconds,
                             Instant classicDue, Instant mlDue,
                             long pauseBusinessSeconds) {
    }

    /** Metrics snapshot for the gated endpoint. */
    public record Snapshot(boolean masterEnabled, int allowedTenants,
                           long observations, long errors,
                           long maxAbsDeltaSeconds,
                           double meanAbsDeltaSeconds,
                           Map<String, Long> byCategory) {
    }

    /**
     * Pure comparison of one suspend/pause window under both cores.
     * Used by live observation and by the corpus runner.
     */
    public Divergence compare(Instant suspendAt, Instant resumeAt,
                              Instant dueBefore, boolean breached,
                              ZoneId zone, WorkingSchedule schedule,
                              HolidayCalendar holidays) {
        long remaining = semantics.classicRemainingSeconds(suspendAt,
                dueBefore, zone, schedule, holidays);
        Instant classicDue = semantics.classicShiftDue(resumeAt, remaining,
                breached, dueBefore, zone, schedule, holidays);
        long pauseBusiness = semantics.pauseBusinessSeconds(suspendAt,
                resumeAt, zone, schedule, holidays);
        Instant mlDue = semantics.mlShiftDue(dueBefore, suspendAt,
                pauseBusiness,
                zone, schedule, holidays);
        long delta = Duration.between(classicDue, mlDue).getSeconds();
        long deltaBusiness = semantics.pauseBusinessSeconds(classicDue,
                mlDue, zone, schedule, holidays);
        String category = classify(delta, deltaBusiness, breached,
                suspendAt, dueBefore, pauseBusiness);
        return new Divergence(category, delta, deltaBusiness, classicDue,
                mlDue, pauseBusiness);
    }

    private String classify(long delta, long deltaBusinessSeconds,
                            boolean breached, Instant suspendAt,
                            Instant dueBefore, long pauseBusinessSeconds) {
        if (delta == 0) {
            return ShadowConstants.CAT_MATCH;
        }
        if (breached || !dueBefore.isAfter(suspendAt)) {
            return ShadowConstants.CAT_BREACHED_FREEZE_VS_SHIFT;
        }
        if (pauseBusinessSeconds == 0) {
            return ShadowConstants.CAT_PAUSE_OUTSIDE_WORKING;
        }
        if (Math.abs(deltaBusinessSeconds) == 1) {
            return ShadowConstants.CAT_ROUNDING_1S;
        }
        return ShadowConstants.CAT_OTHER;
    }

    /**
     * Live shadow hook. No-op unless the gate allows the tenant.
     * {@code actualDueAfter} is what production just wrote; if it
     * differs from its own core's semantics that is drift
     * (ACTUAL_MISMATCH), the loudest signal shadow can raise.
     */
    public void observeResume(String tenantId, String source,
                              Instant suspendAt, Instant resumeAt,
                              Instant dueBefore, boolean breached,
                              Instant actualDueAfter, ZoneId zone,
                              WorkingSchedule schedule,
                              HolidayCalendar holidays) {
        if (!gate.isEnabledFor(tenantId) || dueBefore == null
                || suspendAt == null || resumeAt == null) {
            return;
        }
        try {
            Divergence divergence = compare(suspendAt, resumeAt, dueBefore,
                    breached, zone, schedule, holidays);
            Instant expectedActual = ShadowConstants.SOURCE_ML.equals(source)
                    ? divergence.mlDue() : divergence.classicDue();
            String category = actualDueAfter != null
                    && !actualDueAfter.equals(expectedActual)
                    ? ShadowConstants.CAT_ACTUAL_MISMATCH
                    : divergence.category();
            record(category, divergence.deltaSeconds());
            LOG.info("sla-shadow tenant={} source={} category={} "
                            + "deltaSeconds={} deltaBusinessSeconds={} "
                            + "pauseBusinessSeconds={} "
                            + "classicDue={} mlDue={} actualDue={}",
                    tenantId, source, category, divergence.deltaSeconds(),
                    divergence.deltaBusinessSeconds(),
                    divergence.pauseBusinessSeconds(),
                    divergence.classicDue(), divergence.mlDue(),
                    actualDueAfter);
        } catch (RuntimeException e) {
            errors.incrementAndGet();
            LOG.warn("sla-shadow observation failed tenant={} source={}: {}",
                    tenantId, source, e.toString());
        }
    }

    private void record(String category, long deltaSeconds) {
        observations.incrementAndGet();
        byCategory.computeIfAbsent(category, key -> new AtomicLong())
                .incrementAndGet();
        long abs = Math.abs(deltaSeconds);
        sumAbsDeltaSeconds.addAndGet(abs);
        maxAbsDeltaSeconds.accumulateAndGet(abs, Math::max);
    }

    public Snapshot snapshot() {
        long total = observations.get();
        Map<String, Long> categories = new TreeMap<>();
        byCategory.forEach((key, value) -> categories.put(key, value.get()));
        return new Snapshot(gate.masterEnabled(), gate.allowedTenantCount(),
                total, errors.get(), maxAbsDeltaSeconds.get(),
                total == 0 ? 0.0
                        : (double) sumAbsDeltaSeconds.get() / total,
                categories);
    }

    public SlaShadowGate gate() {
        return gate;
    }
}
