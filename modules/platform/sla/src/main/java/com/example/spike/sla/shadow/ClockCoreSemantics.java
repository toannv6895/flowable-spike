package com.example.spike.sla.shadow;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;

import com.example.spike.sla.api.MlConstants;
import com.example.spike.sla.application.BusinessCalendarEngine;
import com.example.spike.sla.domain.HolidayCalendar;
import com.example.spike.sla.domain.WorkingSchedule;
import org.springframework.stereotype.Component;

/**
 * The two clock-core resume semantics, extracted verbatim from the
 * live services so production and the shadow differential run the
 * exact same code (no parallel reimplementation to drift):
 *
 * <ul>
 *   <li>Classic ({@code SlaRuntimeService}): at suspend, remaining
 *   working seconds are frozen rounded UP by one second; at resume
 *   the due is rebuilt from resume instant + remaining.</li>
 *   <li>Multilevel ({@code MlClockService}): at resume, goal and
 *   deadline shift forward by the pause's business seconds; the
 *   regulator deadline never moves (handled by the caller, which
 *   simply does not shift it).</li>
 *   <li>Shared breached rule (hardening slice A, integrator merge
 *   2026-12-24): a milestone already crossed at pause/suspend start
 *   shifts at most up to that start
 *   ({@link MlConstants#resumeShiftSeconds}) in BOTH cores, so a
 *   long pause never erases the breach. Shadow therefore measures
 *   the remaining divergence (rounding, outside-working pauses,
 *   derivation differences), not the pre-hardening freeze-vs-shift
 *   split.</li>
 * </ul>
 *
 * Both share {@link BusinessCalendarEngine}; divergence is purely
 * these lifecycle rules, which is what shadow mode measures before
 * any unification cutover.
 */
@Component
public class ClockCoreSemantics {

    private final BusinessCalendarEngine engine;

    public ClockCoreSemantics(BusinessCalendarEngine engine) {
        this.engine = engine;
    }

    /** Classic: remaining working seconds at suspend, rounded up. */
    public long classicRemainingSeconds(Instant suspendAt, Instant due,
                                        ZoneId zone, WorkingSchedule schedule,
                                        HolidayCalendar holidays) {
        long seconds = engine.workingSecondsBetween(suspendAt, due, zone,
                schedule, holidays);
        return due.isAfter(suspendAt) && seconds >= 0 ? seconds + 1 : seconds;
    }

    /**
     * Classic: rebuild due at resume. Already crossed at suspend:
     * shift at most up to the suspend instant (shared MlConstants
     * rule) -- the freeze preserves the overdue amount. The
     * suspended business length is derived from the due and the
     * remaining snapshot: overdue then, overdue now.
     */
    public Instant classicShiftDue(Instant resumeAt, Long remainingSeconds,
                                   boolean breached, Instant currentDue,
                                   ZoneId zone, WorkingSchedule schedule,
                                   HolidayCalendar holidays) {
        if (remainingSeconds == null || currentDue == null) {
            return currentDue;
        }
        if (breached || remainingSeconds < 0) {
            long overdueAtSuspend = Math.max(0, -remainingSeconds);
            long overdueNow = Math.max(0, engine
                    .workingSecondsBetween(currentDue, resumeAt, zone,
                            schedule, holidays));
            long suspendedBusiness = Math.max(0,
                    overdueNow - overdueAtSuspend);
            long shift = MlConstants.resumeShiftSeconds(true,
                    overdueAtSuspend, suspendedBusiness);
            return shift <= 0 ? currentDue
                    : engine.addWorkingTime(currentDue,
                            Duration.ofSeconds(shift), zone, schedule,
                            holidays);
        }
        return engine.addWorkingTime(resumeAt,
                Duration.ofSeconds(remainingSeconds), zone, schedule,
                holidays);
    }

    /**
     * ML: shift a milestone by the pause business seconds, capped
     * at the pause start when the milestone was already crossed
     * then (shared MlConstants rule with the classic resume).
     */
    public Instant mlShiftDue(Instant currentDue, Instant pauseStartedAt,
                              long pauseBusinessSeconds,
                              ZoneId zone, WorkingSchedule schedule,
                              HolidayCalendar holidays) {
        if (currentDue == null || pauseBusinessSeconds <= 0) {
            return currentDue;
        }
        boolean passed = MlConstants.passedBeforePause(currentDue,
                pauseStartedAt);
        long overdue = passed ? engine.workingSecondsBetween(currentDue,
                pauseStartedAt, zone, schedule, holidays) : 0;
        long shift = MlConstants.resumeShiftSeconds(passed, overdue,
                pauseBusinessSeconds);
        return shift <= 0 ? currentDue : engine.addWorkingTime(currentDue,
                Duration.ofSeconds(shift), zone, schedule, holidays);
    }

    /** Business seconds of a pause window (ML accounting). */
    public long pauseBusinessSeconds(Instant from, Instant to, ZoneId zone,
                                     WorkingSchedule schedule,
                                     HolidayCalendar holidays) {
        return engine.workingSecondsBetween(from, to, zone, schedule,
                holidays);
    }
}
