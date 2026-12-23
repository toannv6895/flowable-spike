package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import com.example.spike.sla.application.BusinessCalendarEngine;
import com.example.spike.sla.domain.HolidayCalendar;
import com.example.spike.sla.application.SlaDefinitionValidator;
import com.example.spike.sla.domain.SlaDefinition;
import com.example.spike.sla.domain.WorkingSchedule;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/** Pure working-time arithmetic tests (SLA-03/SLA-08). 2026-12-14 is a Monday. */
class SlaCalendarTest {

    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    private final BusinessCalendarEngine engine = new BusinessCalendarEngine();
    private final WorkingSchedule standard = WorkingSchedule.preset("standard");

    private Instant local(String dateTime, ZoneId zone) {
        return java.time.LocalDateTime.parse(dateTime).atZone(zone).toInstant();
    }

    @Test
    void fridayAfternoonPlusTwoHoursLandsMondayMorning() {
        Instant due = engine.addWorkingTime(local("2026-12-18T16:00:00", VN),
                Duration.ofHours(2), VN, standard, null);
        assertThat(due).isEqualTo(local("2026-12-21T09:00:00", VN));
    }

    @Test
    void oneDayIsOneFullWorkingDay() {
        Duration oneDay = engine.toDuration(1, "day", standard);
        assertThat(oneDay).isEqualTo(Duration.ofHours(9));
        Instant due = engine.addWorkingTime(local("2026-12-14T10:00:00", VN), oneDay, VN, standard, null);
        assertThat(due).isEqualTo(local("2026-12-15T10:00:00", VN));
    }

    @Test
    void startOutsideWorkingHoursBeginsNextWorkingInterval() {
        Instant due = engine.addWorkingTime(local("2026-12-19T10:00:00", VN), // Saturday
                Duration.ofHours(1), VN, standard, null);
        assertThat(due).isEqualTo(local("2026-12-21T09:00:00", VN));
    }

    @Test
    void sundayPresetWeekendIsFridaySaturday() {
        WorkingSchedule sunday = WorkingSchedule.preset("sunday");
        Instant due = engine.addWorkingTime(local("2026-12-17T16:00:00", VN), // Thursday
                Duration.ofHours(2), VN, sunday, null);
        assertThat(due).isEqualTo(local("2026-12-20T09:00:00", VN)); // Sunday
    }

    @Test
    void plusPresetWorksSaturday() {
        WorkingSchedule plus = WorkingSchedule.preset("plus");
        Instant due = engine.addWorkingTime(local("2026-12-18T16:00:00", VN),
                Duration.ofHours(2), VN, plus, null);
        assertThat(due).isEqualTo(local("2026-12-19T09:00:00", VN)); // Saturday
    }

    @Test
    void fullDayHolidayIsSkipped() {
        HolidayCalendar holidays = new HolidayCalendar("vn", "VN", "default", null, 1,
                List.of(new HolidayCalendar.Holiday("Monday off", 12, 21, 2026, false, null, null)));
        Instant due = engine.addWorkingTime(local("2026-12-18T16:00:00", VN),
                Duration.ofHours(2), VN, standard, holidays);
        assertThat(due).isEqualTo(local("2026-12-22T09:00:00", VN)); // Tuesday
    }

    @Test
    void recurringHolidayAppliesEveryYear() {
        HolidayCalendar holidays = new HolidayCalendar("vn", "VN", "default", null, 1,
                List.of(new HolidayCalendar.Holiday("New year", 1, 1, null, true, null, null)));
        Instant due = engine.addWorkingTime(local("2026-12-31T16:00:00", VN), // Thursday
                Duration.ofHours(2), VN, standard, holidays);
        assertThat(due).isEqualTo(local("2027-01-04T09:00:00", VN)); // Monday, Jan 1 holiday + weekend
    }

    @Test
    void halfDayHolidayClipsWorkingInterval() {
        HolidayCalendar holidays = new HolidayCalendar("vn", "VN", "default", null, 1,
                List.of(new HolidayCalendar.Holiday("Monday afternoon off", 12, 14, 2026, false,
                        "12:00", "17:00")));
        Instant due = engine.addWorkingTime(local("2026-12-14T11:00:00", VN),
                Duration.ofHours(2), VN, standard, holidays);
        assertThat(due).isEqualTo(local("2026-12-15T09:00:00", VN));
    }

    @Test
    void subtractWorkingTimeForEscalationBeforeDue() {
        Instant fireAt = engine.subtractWorkingTime(local("2026-12-21T09:00:00", VN),
                Duration.ofHours(2), VN, standard, null);
        assertThat(fireAt).isEqualTo(local("2026-12-18T16:00:00", VN));
    }

    @Test
    void dstTransitionKeepsLocalWorkingHours() {
        ZoneId newYork = ZoneId.of("America/New_York");
        // DST springs forward Sunday 2026-03-08; Friday 16:00 EST + 2 working hours
        // must land Monday 09:00 EDT.
        Instant due = engine.addWorkingTime(local("2026-03-06T16:00:00", newYork),
                Duration.ofHours(2), newYork, standard, null);
        assertThat(due).isEqualTo(local("2026-03-09T09:00:00", newYork));
        assertThat(due.atZone(newYork).getOffset().getTotalSeconds()).isEqualTo(-4 * 3600);
    }

    @Test
    void workingSecondsBetweenCountsOnlyWorkingTime() {
        long seconds = engine.workingSecondsBetween(local("2026-12-18T16:00:00", VN),
                local("2026-12-21T09:00:00", VN), VN, standard, null);
        assertThat(seconds).isEqualTo(2 * 3600);
    }

    @Test
    void alwaysCalendarIsPlainElapsedTime() {
        Instant start = local("2026-12-18T16:00:00", VN);
        Instant due = engine.addWorkingTime(start, Duration.ofHours(4), VN,
                WorkingSchedule.always(), null);
        assertThat(due).isEqualTo(start.plus(Duration.ofHours(4)));
    }

    /** Mon-Fri 08:00-12:00 + 13:00-17:00, lunch excluded (8 working hours). */
    private WorkingSchedule lunchSchedule() {
        List<SlaDefinition.WorkingInterval> day = List.of(
                new SlaDefinition.WorkingInterval("08:00", "12:00"),
                new SlaDefinition.WorkingInterval("13:00", "17:00"));
        return WorkingSchedule.fromIntervals(Map.of(
                "MONDAY", day, "TUESDAY", day, "WEDNESDAY", day,
                "THURSDAY", day, "FRIDAY", day));
    }

    @Test
    void dueAcrossLunchBreakExcludesMiddayHour() {
        Instant due = engine.addWorkingTime(local("2026-12-14T11:00:00", VN),
                Duration.ofHours(2), VN, lunchSchedule(), null);
        assertThat(due).isEqualTo(local("2026-12-14T14:00:00", VN));
    }

    @Test
    void startDuringLunchBeginsAtAfternoonInterval() {
        Instant due = engine.addWorkingTime(local("2026-12-14T12:30:00", VN),
                Duration.ofHours(1), VN, lunchSchedule(), null);
        assertThat(due).isEqualTo(local("2026-12-14T14:00:00", VN));
    }

    @Test
    void splitShiftWithThreeIntervals() {
        List<SlaDefinition.WorkingInterval> day = List.of(
                new SlaDefinition.WorkingInterval("06:00", "09:00"),
                new SlaDefinition.WorkingInterval("11:00", "14:00"),
                new SlaDefinition.WorkingInterval("16:00", "20:00"));
        WorkingSchedule split = WorkingSchedule.fromIntervals(Map.of("MONDAY", day));
        Instant due = engine.addWorkingTime(local("2026-12-14T08:00:00", VN),
                Duration.ofHours(4), VN, split, null);
        // 08-09 (1h) + 11-14 (3h) = 14:00
        assertThat(due).isEqualTo(local("2026-12-14T14:00:00", VN));
    }

    @Test
    void weekendPlusLunchAndOneDayIsEightWorkingHours() {
        WorkingSchedule lunch = lunchSchedule();
        assertThat(engine.toDuration(1, "day", lunch)).isEqualTo(Duration.ofHours(8));
        Instant due = engine.addWorkingTime(local("2026-12-18T11:00:00", VN), // Friday
                Duration.ofHours(8), VN, lunch, null);
        // Friday 11-12 + 13-17 = 5h, Monday 08-11 = 3h
        assertThat(due).isEqualTo(local("2026-12-21T11:00:00", VN));
    }

    @Test
    void halfDayHolidayClipsMultiIntervalDay() {
        HolidayCalendar holidays = new HolidayCalendar("vn", "VN", "default", null, 1,
                List.of(new HolidayCalendar.Holiday("Monday afternoon off", 12, 14, 2026, false,
                        "13:00", "17:00")));
        Instant due = engine.addWorkingTime(local("2026-12-14T11:00:00", VN),
                Duration.ofHours(2), VN, lunchSchedule(), holidays);
        // Monday 11-12 = 1h, afternoon off, Tuesday 08-09 = 1h
        assertThat(due).isEqualTo(local("2026-12-15T09:00:00", VN));
    }

    @Test
    void subtractAcrossLunchForEscalationBeforeDue() {
        Instant fireAt = engine.subtractWorkingTime(local("2026-12-14T14:00:00", VN),
                Duration.ofHours(2), VN, lunchSchedule(), null);
        assertThat(fireAt).isEqualTo(local("2026-12-14T11:00:00", VN));
    }

    @Test
    void validatorAcceptsCustomIntervalsAndRejectsOverlap() {
        SlaDefinitionValidator validator = new SlaDefinitionValidator();
        ObjectMapper mapper = new ObjectMapper();
        String base = "{\"key\":\"k\",\"name\":\"K\",\"slaType\":\"completion\","
                + "\"businessCalendarType\":\"working_week\","
                + "\"completionDueDateValue\":\"4\",\"completionDueDateTimeUnit\":\"hour\","
                + "\"workingWeekIntervals\":{%s}}";
        var ok = validator.validate(mapper.readTree(base.formatted(
                "\"MONDAY\":[{\"start\":\"08:00\",\"end\":\"12:00\"},"
                        + "{\"start\":\"13:00\",\"end\":\"17:00\"}]")));
        assertThat(ok).isEmpty();
        var overlap = validator.validate(mapper.readTree(base.formatted(
                "\"MONDAY\":[{\"start\":\"08:00\",\"end\":\"13:00\"},"
                        + "{\"start\":\"12:00\",\"end\":\"17:00\"}]")));
        assertThat(overlap).extracting("problemId")
                .contains("invalidWorkingWeekIntervals");
        var badDay = validator.validate(mapper.readTree(base.formatted(
                "\"FUNDAY\":[{\"start\":\"08:00\",\"end\":\"17:00\"}]")));
        assertThat(badDay).extracting("problemId").contains("invalidWorkingWeekIntervals");
        var empty = validator.validate(mapper.readTree(base.formatted("")));
        assertThat(empty).extracting("problemId").contains("invalidWorkingWeekIntervals");
    }
}
