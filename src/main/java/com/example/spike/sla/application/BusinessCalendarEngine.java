package com.example.spike.sla.application;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

import com.example.spike.sla.domain.HolidayCalendar;
import com.example.spike.sla.domain.TimeUnits;
import com.example.spike.sla.domain.WorkingSchedule;
import org.springframework.stereotype.Component;

/**
 * Pure working-time arithmetic (SLA-03 + SLA-08).
 *
 * Semantics, per PRD: only working intervals count; a start outside working
 * time begins counting at the next working interval; "1 day" is one full
 * working day. Holiday calendars clip working intervals (full or partial
 * day). All instants are UTC; the tenant timezone decides local dates/times,
 * so DST transitions shorten/lengthen the affected local day naturally.
 * A 24/7 schedule ignores holidays and is plain elapsed time.
 */
@Component
public class BusinessCalendarEngine {

    private static final int MAX_DAY_SCAN = 3660;

    /** Converts a due-date value+unit into a working-time duration. */
    public Duration toDuration(double value, String unit, WorkingSchedule schedule) {
        return switch (unit == null ? "" : unit) {
            case TimeUnits.SECOND -> Duration.ofSeconds(Math.round(value));
            case TimeUnits.MINUTE -> Duration.ofSeconds(Math.round(value * 60));
            case TimeUnits.HOUR -> Duration.ofSeconds(Math.round(value * 3600));
            case TimeUnits.DAY -> Duration.ofSeconds(
                    Math.round(value * schedule.workingDayLength().getSeconds()));
            default -> throw new IllegalArgumentException("Unknown time unit " + unit);
        };
    }

    /** Adds working time to a start instant. */
    public Instant addWorkingTime(Instant start, Duration amount, ZoneId zone,
                                  WorkingSchedule schedule, HolidayCalendar holidays) {
        if (schedule.isAlways()) {
            return start.plus(amount);
        }
        long remaining = amount.getSeconds();
        ZonedDateTime cursor = start.atZone(zone);
        for (int scanned = 0; scanned < MAX_DAY_SCAN; scanned++) {
            for (Interval interval : intervalsOn(cursor.toLocalDate(), zone, schedule, holidays)) {
                Instant segStart = interval.start().toInstant();
                Instant segEnd = interval.end().toInstant();
                Instant from = cursor.toInstant().isAfter(segStart) ? cursor.toInstant() : segStart;
                if (!from.isBefore(segEnd)) {
                    continue;
                }
                long available = Duration.between(from, segEnd).getSeconds();
                if (remaining <= available) {
                    return from.plusSeconds(remaining);
                }
                remaining -= available;
            }
            cursor = cursor.toLocalDate().plusDays(1).atStartOfDay(zone);
        }
        throw new IllegalStateException("No working time found within scan window");
    }

    /** Subtracts working time from an instant (escalation "before due"). */
    public Instant subtractWorkingTime(Instant end, Duration amount, ZoneId zone,
                                       WorkingSchedule schedule, HolidayCalendar holidays) {
        if (schedule.isAlways()) {
            return end.minus(amount);
        }
        long remaining = amount.getSeconds();
        ZonedDateTime cursor = end.atZone(zone);
        for (int scanned = 0; scanned < MAX_DAY_SCAN; scanned++) {
            List<Interval> intervals = intervalsOn(cursor.toLocalDate(), zone, schedule, holidays);
            for (int i = intervals.size() - 1; i >= 0; i--) {
                Instant segStart = intervals.get(i).start().toInstant();
                Instant segEnd = intervals.get(i).end().toInstant();
                Instant to = cursor.toInstant().isBefore(segEnd) ? cursor.toInstant() : segEnd;
                if (!to.isAfter(segStart)) {
                    continue;
                }
                long available = Duration.between(segStart, to).getSeconds();
                if (remaining <= available) {
                    return to.minusSeconds(remaining);
                }
                remaining -= available;
            }
            cursor = cursor.toLocalDate().minusDays(1).atTime(LocalTime.MAX).atZone(zone);
        }
        throw new IllegalStateException("No working time found within scan window");
    }

    /** Working seconds between two instants; negative when end is before start. */
    public long workingSecondsBetween(Instant start, Instant end, ZoneId zone,
                                      WorkingSchedule schedule, HolidayCalendar holidays) {
        if (end.isBefore(start)) {
            return -workingSecondsBetween(end, start, zone, schedule, holidays);
        }
        if (schedule.isAlways()) {
            return Duration.between(start, end).getSeconds();
        }
        long total = 0;
        LocalDate day = start.atZone(zone).toLocalDate();
        LocalDate lastDay = end.atZone(zone).toLocalDate();
        while (!day.isAfter(lastDay)) {
            for (Interval interval : intervalsOn(day, zone, schedule, holidays)) {
                Instant from = start.isAfter(interval.start().toInstant()) ? start : interval.start().toInstant();
                Instant to = end.isBefore(interval.end().toInstant()) ? end : interval.end().toInstant();
                if (from.isBefore(to)) {
                    total += Duration.between(from, to).getSeconds();
                }
            }
            day = day.plusDays(1);
        }
        return total;
    }

    /** Working intervals on a local date after holiday clipping. */
    List<Interval> intervalsOn(LocalDate date, ZoneId zone, WorkingSchedule schedule,
                               HolidayCalendar holidays) {
        List<WorkingSchedule.TimeInterval> dayIntervals = schedule.intervalsOn(date.getDayOfWeek());
        if (dayIntervals.isEmpty()) {
            return List.of();
        }
        List<Interval> intervals = new ArrayList<>();
        for (WorkingSchedule.TimeInterval interval : dayIntervals) {
            intervals.add(new Interval(date.atTime(interval.start()).atZone(zone),
                    date.atTime(interval.end()).atZone(zone)));
        }
        if (holidays == null) {
            return intervals;
        }
        for (HolidayCalendar.Holiday holiday : holidays.safeHolidays()) {
            if (!holiday.appliesTo(date)) {
                continue;
            }
            if (holiday.isFullDay()) {
                return List.of();
            }
            // Partial-day holiday clips every interval of the day; a missing
            // bound defaults to the day's first start / last end.
            LocalTime offStart = parseTime(holiday.offStart(), dayIntervals.get(0).start());
            LocalTime offEnd = parseTime(holiday.offEnd(),
                    dayIntervals.get(dayIntervals.size() - 1).end());
            ZonedDateTime offFrom = date.atTime(offStart).atZone(zone);
            ZonedDateTime offTo = date.atTime(offEnd).atZone(zone);
            List<Interval> clipped = new ArrayList<>();
            for (Interval interval : intervals) {
                if (interval.start().isBefore(offFrom)) {
                    clipped.add(new Interval(interval.start(),
                            interval.end().isBefore(offFrom) ? interval.end() : offFrom));
                }
                if (interval.end().isAfter(offTo)) {
                    clipped.add(new Interval(
                            interval.start().isAfter(offTo) ? interval.start() : offTo, interval.end()));
                }
            }
            intervals = clipped.stream().filter(i -> i.start().isBefore(i.end())).toList();
        }
        return intervals;
    }

    private LocalTime parseTime(String value, LocalTime fallback) {
        return value == null || value.isBlank() ? fallback : LocalTime.parse(value.trim());
    }

    record Interval(ZonedDateTime start, ZonedDateTime end) {
    }
}
