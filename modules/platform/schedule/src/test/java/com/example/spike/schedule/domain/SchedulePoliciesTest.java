package com.example.spike.schedule.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

/** QA đối kháng misfire/cutoff/calendar/backoff. */
class SchedulePoliciesTest {

    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");

    private WorkingCalendar office() {
        var window = List.of(new WorkingCalendar.Window(
                LocalTime.of(8, 0), LocalTime.of(17, 0)));
        return new WorkingCalendar("office", "Văn phòng", VN,
                Map.of(DayOfWeek.MONDAY, window,
                        DayOfWeek.TUESDAY, window,
                        DayOfWeek.WEDNESDAY, window,
                        DayOfWeek.THURSDAY, window,
                        DayOfWeek.FRIDAY, window),
                Set.of(LocalDate.of(2026, 1, 1)), Map.of());
    }

    @Test
    void misfirePolicies() {
        Instant now = Instant.parse("2026-01-10T00:00:00Z");
        List<ZonedDateTime> occ = List.of(
                ZonedDateTime.of(2026, 1, 5, 8, 0, 0, 0, VN),
                ZonedDateTime.of(2026, 1, 6, 8, 0, 0, 0, VN),
                ZonedDateTime.of(2026, 1, 7, 8, 0, 0, 0, VN),
                ZonedDateTime.of(2026, 1, 12, 8, 0, 0, 0, VN));
        assertEquals(1, SchedulePolicies.applyMisfire(occ, now,
                Duration.ofMinutes(5), SchedulePolicies.Misfire.SKIP,
                10).size());
        var once = SchedulePolicies.applyMisfire(occ, now,
                Duration.ofMinutes(5),
                SchedulePolicies.Misfire.FIRE_ONCE, 10);
        assertEquals(2, once.size());
        assertEquals(7, once.get(0).toLocalDate().getDayOfMonth());
        assertEquals(3, SchedulePolicies.applyMisfire(occ, now,
                Duration.ofMinutes(5),
                SchedulePolicies.Misfire.FIRE_ALL_CAPPED, 2).size());
    }

    @Test
    void weekendAndHolidayShiftToNextWorking() {
        // Thứ Bảy 2026-01-03 09:00 -> Thứ Hai 2026-01-05 08:00.
        var adjusted = SchedulePolicies.adjust(
                ZonedDateTime.of(2026, 1, 3, 9, 0, 0, 0, VN),
                office(), SchedulePolicies.Adjust.NEXT_WORKING,
                null, SchedulePolicies.Cutoff.NONE);
        assertEquals(ZonedDateTime.of(2026, 1, 5, 8, 0, 0, 0, VN),
                adjusted.orElseThrow());
        // Ngày lễ 2026-01-01 (Thứ Năm) + SKIP = bỏ.
        assertTrue(SchedulePolicies.adjust(
                ZonedDateTime.of(2026, 1, 1, 9, 0, 0, 0, VN),
                office(), SchedulePolicies.Adjust.SKIP,
                null, SchedulePolicies.Cutoff.NONE).isEmpty());
    }

    @Test
    void cutoffShiftsToNextWorkingDayKeepingWallTime() {
        // Thứ Sáu 16:00 sau cutoff 15:00 -> Thứ Hai 16:00.
        var adjusted = SchedulePolicies.adjust(
                ZonedDateTime.of(2026, 1, 2, 16, 0, 0, 0, VN),
                office(), SchedulePolicies.Adjust.NONE,
                LocalTime.of(15, 0),
                SchedulePolicies.Cutoff.SHIFT_NEXT_WORKING_DAY);
        assertEquals(ZonedDateTime.of(2026, 1, 5, 16, 0, 0, 0, VN),
                adjusted.orElseThrow());
        assertTrue(SchedulePolicies.adjust(
                ZonedDateTime.of(2026, 1, 2, 16, 0, 0, 0, VN),
                office(), SchedulePolicies.Adjust.NONE,
                LocalTime.of(15, 0),
                SchedulePolicies.Cutoff.SKIP).isEmpty());
    }

    @Test
    void backoffGrowsAndCaps() {
        assertTrue(SchedulePolicies.backoff(1, "k").getSeconds() >= 30);
        assertTrue(SchedulePolicies.backoff(3, "k").getSeconds()
                > SchedulePolicies.backoff(1, "k").getSeconds());
        assertTrue(SchedulePolicies.backoff(20, "k").getSeconds()
                <= 3615);
        assertEquals(SchedulePolicies.backoff(2, "same"),
                SchedulePolicies.backoff(2, "same"));
    }
}
