package com.example.spike.sla.domain;

import com.example.spike.sla.api.SlaException;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalTime;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A working-week pattern: for each working day, the list of working
 * intervals within that day (multi-interval, so lunch breaks and split
 * shifts are excluded from SLA time). Presets are data, not logic, so
 * Sunday presets cost nothing extra; presets keep a single continuous
 * interval to preserve parity with the Enterprise presets. A null map
 * means 24/7.
 */
public record WorkingSchedule(Map<DayOfWeek, List<TimeInterval>> intervalsByDay) {

    /** One continuous working interval within a day, start before end. */
    public record TimeInterval(LocalTime start, LocalTime end) {
        public Duration length() {
            return Duration.between(start, end);
        }
    }

    public boolean isAlways() {
        return intervalsByDay == null;
    }

    public boolean isWorkingDay(DayOfWeek day) {
        return isAlways() || intervalsByDay.containsKey(day);
    }

    /** Working intervals on a weekday, in chronological order; empty when off. */
    public List<TimeInterval> intervalsOn(DayOfWeek day) {
        return isAlways() ? List.of() : intervalsByDay.getOrDefault(day, List.of());
    }

    /**
     * Length of one full working day; the unit for "1 day" due dates. When
     * days differ (for example a half-day Saturday) the longest day is the
     * standard day.
     */
    public Duration workingDayLength() {
        if (isAlways()) {
            return Duration.ofHours(24);
        }
        return intervalsByDay.values().stream()
                .map(intervals -> intervals.stream().map(TimeInterval::length)
                        .reduce(Duration.ZERO, Duration::plus))
                .max(Comparator.naturalOrder())
                .orElse(Duration.ZERO);
    }

    public static WorkingSchedule always() {
        return new WorkingSchedule(null);
    }

    /**
     * Custom working week from definition JSON: weekday name (MONDAY..SUNDAY,
     * case-insensitive) to its interval list. Validates shape so a bad
     * schedule fails fast instead of producing wrong due dates.
     */
    public static WorkingSchedule fromIntervals(
            Map<String, List<SlaDefinition.WorkingInterval>> raw) {
        if (raw == null || raw.isEmpty()) {
            throw invalid("workingWeekIntervals must define at least one working day");
        }
        Map<DayOfWeek, List<TimeInterval>> byDay = new EnumMap<>(DayOfWeek.class);
        for (Map.Entry<String, List<SlaDefinition.WorkingInterval>> entry : raw.entrySet()) {
            DayOfWeek day;
            try {
                day = DayOfWeek.valueOf(entry.getKey().trim().toUpperCase());
            } catch (RuntimeException e) {
                throw invalid("Unknown weekday in workingWeekIntervals: " + entry.getKey());
            }
            byDay.put(day, parseIntervals(day, entry.getValue()));
        }
        return new WorkingSchedule(Map.copyOf(byDay));
    }

    private static List<TimeInterval> parseIntervals(
            DayOfWeek day, List<SlaDefinition.WorkingInterval> raw) {
        if (raw == null || raw.isEmpty()) {
            throw invalid("workingWeekIntervals." + day + " must list at least one interval");
        }
        List<TimeInterval> intervals = raw.stream().map(interval -> {
            try {
                return new TimeInterval(LocalTime.parse(interval.start().trim()),
                        LocalTime.parse(interval.end().trim()));
            } catch (RuntimeException e) {
                throw invalid("workingWeekIntervals." + day
                        + " intervals need start/end as HH:mm");
            }
        }).sorted(Comparator.comparing(TimeInterval::start)).toList();
        LocalTime previousEnd = null;
        for (TimeInterval interval : intervals) {
            if (!interval.start().isBefore(interval.end())) {
                throw invalid("workingWeekIntervals." + day + " interval start must be before end");
            }
            if (previousEnd != null && interval.start().isBefore(previousEnd)) {
                throw invalid("workingWeekIntervals." + day + " intervals must not overlap");
            }
            previousEnd = interval.end();
        }
        return intervals;
    }

    private static SlaException invalid(String message) {
        return new SlaException(ErrorCodes.DEFINITION_INVALID, 400, message);
    }

    private static WorkingSchedule singleInterval(Set<DayOfWeek> days, int startHour, int endHour) {
        Map<DayOfWeek, List<TimeInterval>> byDay = new EnumMap<>(DayOfWeek.class);
        List<TimeInterval> interval = List.of(
                new TimeInterval(LocalTime.of(startHour, 0), LocalTime.of(endHour, 0)));
        days.forEach(day -> byDay.put(day, interval));
        return new WorkingSchedule(Map.copyOf(byDay));
    }

    public static WorkingSchedule preset(String preset) {
        Set<DayOfWeek> monFri = Set.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY,
                DayOfWeek.THURSDAY, DayOfWeek.FRIDAY);
        Set<DayOfWeek> monSat = Set.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY,
                DayOfWeek.THURSDAY, DayOfWeek.FRIDAY, DayOfWeek.SATURDAY);
        Set<DayOfWeek> sunThu = Set.of(DayOfWeek.SUNDAY, DayOfWeek.MONDAY, DayOfWeek.TUESDAY,
                DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY);
        return switch (preset == null ? "" : preset) {
            case CalendarTypes.PRESET_STANDARD -> singleInterval(monFri, 8, 17);
            case CalendarTypes.PRESET_EXTENDED -> singleInterval(monFri, 7, 19);
            case CalendarTypes.PRESET_PLUS -> singleInterval(monSat, 8, 17);
            case CalendarTypes.PRESET_PLUS_EXTENDED -> singleInterval(monSat, 7, 19);
            case CalendarTypes.PRESET_SUNDAY -> singleInterval(sunThu, 8, 17);
            case CalendarTypes.PRESET_SUNDAY_EXTENDED -> singleInterval(sunThu, 7, 19);
            default -> throw new SlaException(ErrorCodes.DEFINITION_INVALID, 400,
                    "Unknown working week preset " + preset);
        };
    }
}
