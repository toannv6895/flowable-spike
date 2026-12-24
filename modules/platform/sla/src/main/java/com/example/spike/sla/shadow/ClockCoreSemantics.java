package com.example.spike.sla.shadow;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;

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
 *   the due is rebuilt from resume instant + remaining. A breached
 *   or already-negative remaining leaves the due frozen.</li>
 *   <li>Multilevel ({@code MlClockService}): at resume, goal and
 *   deadline shift forward by the pause's business seconds; the
 *   regulator deadline never moves (handled by the caller, which
 *   simply does not shift it). No breached freeze.</li>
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

    /** Classic: rebuild due at resume; breached due stays frozen. */
    public Instant classicShiftDue(Instant resumeAt, Long remainingSeconds,
                                   boolean breached, Instant currentDue,
                                   ZoneId zone, WorkingSchedule schedule,
                                   HolidayCalendar holidays) {
        if (remainingSeconds == null || currentDue == null) {
            return currentDue;
        }
        if (breached || remainingSeconds < 0) {
            return currentDue;
        }
        return engine.addWorkingTime(resumeAt,
                Duration.ofSeconds(remainingSeconds), zone, schedule, holidays);
    }

    /** ML: shift a milestone by the pause business seconds. */
    public Instant mlShiftDue(Instant currentDue, long pauseBusinessSeconds,
                              ZoneId zone, WorkingSchedule schedule,
                              HolidayCalendar holidays) {
        if (currentDue == null || pauseBusinessSeconds <= 0) {
            return currentDue;
        }
        return engine.addWorkingTime(currentDue,
                Duration.ofSeconds(pauseBusinessSeconds), zone, schedule,
                holidays);
    }

    /** Business seconds of a pause window (ML accounting). */
    public long pauseBusinessSeconds(Instant from, Instant to, ZoneId zone,
                                     WorkingSchedule schedule,
                                     HolidayCalendar holidays) {
        return engine.workingSecondsBetween(from, to, zone, schedule,
                holidays);
    }
}
