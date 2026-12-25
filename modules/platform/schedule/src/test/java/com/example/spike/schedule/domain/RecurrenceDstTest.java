package com.example.spike.schedule.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;

import com.example.spike.schedule.api.ScheduleException;
import org.junit.jupiter.api.Test;

/** QA đối kháng DST/recurrence: gap, overlap, tháng ngắn, allowlist. */
class RecurrenceDstTest {

    private static final ZoneId NY = ZoneId.of("America/New_York");

    @Test
    void dstGapShiftsForwardOnce() {
        // 2026-03-08 02:30 không tồn tại ở New York (spring forward).
        List<ZonedDateTime> out = RecurrenceExpander.expand(
                "FREQ=DAILY;COUNT=3",
                LocalDateTime.of(2026, 3, 7, 2, 30), NY,
                Instant.parse("2026-03-01T00:00:00Z"),
                Instant.parse("2026-03-20T00:00:00Z"));
        assertEquals(3, out.size());
        assertEquals(LocalDateTime.of(2026, 3, 8, 3, 30),
                out.get(1).toLocalDateTime());
    }

    @Test
    void dstOverlapRunsOnceAtEarlierOffset() {
        // 2026-11-01 01:30 xảy ra hai lần; chỉ chạy lần đầu (-04:00).
        List<ZonedDateTime> out = RecurrenceExpander.expand(
                "FREQ=DAILY;COUNT=3",
                LocalDateTime.of(2026, 10, 31, 1, 30), NY,
                Instant.parse("2026-10-01T00:00:00Z"),
                Instant.parse("2026-11-20T00:00:00Z"));
        assertEquals(3, out.size());
        assertEquals("-04:00", out.get(1).getOffset().toString());
        assertEquals(1, out.stream()
                .filter(d -> d.toLocalDate().getDayOfMonth() == 1
                        && d.toLocalDate().getMonthValue() == 11)
                .count());
    }

    @Test
    void monthlyLastDayAndWeeklyByDay() {
        List<ZonedDateTime> monthly = RecurrenceExpander.expand(
                "FREQ=MONTHLY;BYMONTHDAY=-1;COUNT=3",
                LocalDateTime.of(2026, 1, 31, 23, 59),
                ZoneId.of("Asia/Ho_Chi_Minh"),
                Instant.parse("2026-01-01T00:00:00Z"),
                Instant.parse("2026-06-01T00:00:00Z"));
        assertEquals(List.of(31, 28, 31), monthly.stream()
                .map(d -> d.toLocalDate().getDayOfMonth()).toList());
        List<ZonedDateTime> weekly = RecurrenceExpander.expand(
                "FREQ=WEEKLY;BYDAY=MO,WE,FR;COUNT=3",
                LocalDateTime.of(2026, 1, 5, 8, 0),
                ZoneId.of("Asia/Ho_Chi_Minh"),
                Instant.parse("2026-01-01T00:00:00Z"),
                Instant.parse("2026-02-01T00:00:00Z"));
        assertEquals(3, weekly.size());
        assertTrue(weekly.stream().allMatch(
                d -> d.toLocalTime().getHour() == 8));
    }

    @Test
    void rejectsSecondlyAndGarbage() {
        assertThrows(ScheduleException.class, () ->
                RecurrenceExpander.validate("FREQ=SECONDLY;COUNT=3"));
        assertThrows(ScheduleException.class, () ->
                RecurrenceExpander.validate("không phải rrule"));
        assertThrows(ScheduleException.class, () ->
                RecurrenceExpander.validate("COUNT=3"));
    }

    @Test
    void occurrenceCapEnforced() {
        List<ZonedDateTime> out = RecurrenceExpander.expand(
                "FREQ=MINUTELY",
                LocalDateTime.of(2026, 1, 1, 0, 0),
                ZoneId.of("UTC"),
                Instant.parse("2026-01-01T00:00:00Z"),
                Instant.parse("2027-01-01T00:00:00Z"));
        assertEquals(RecurrenceExpander.MAX_OCCURRENCES, out.size());
    }
}
