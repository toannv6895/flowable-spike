package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.example.spike.report.domain.ReportDefinitionValidator;
import com.example.spike.report.domain.ReportMath;

/** robert4 datetime/timezone: one semantics — Instant/offset
 *  convert into the report zone, naive is wall time, DATE is the
 *  calendar date in the zone; midnight boundary is the seed. */
class ReportRobert4DateTimeTest {

    @Test
    void instantAtMidnightBoundaryUsesReportZone() {
        // 17:30Z = 00:30 next day in Asia/Ho_Chi_Minh.
        Instant instant = Instant.parse("2026-01-01T17:30:00Z");
        assertEquals("02/01/2026 00:30", ReportMath.formatDateTime(
                instant, "dd/MM/yyyy HH:mm", null));
        assertEquals("01/01/2026 17:30", ReportMath.formatDateTime(
                instant, "dd/MM/yyyy HH:mm", "UTC"));
        assertEquals("02/01/2026", ReportMath.formatDateTime(
                "2026-01-01T17:30:00Z", "dd/MM/yyyy", null));
        assertEquals("02/01/2026", ReportMath.formatDateTime(
                "2026-01-01T19:30:00+02:00", "dd/MM/yyyy", null));
    }

    @Test
    void naiveIsWallTimeAndDateIsCalendarDate() {
        assertEquals("01/01/2026 00:30", ReportMath.formatDateTime(
                LocalDateTime.of(2026, 1, 1, 0, 30),
                "dd/MM/yyyy HH:mm", null));
        assertEquals("01/01/2026", ReportMath.formatDateTime(
                "2026-01-01T00:30:00", "dd/MM/yyyy", null));
        assertEquals("01/01/2026", ReportMath.formatDateTime(
                LocalDate.of(2026, 1, 1), "dd/MM/yyyy", "UTC"));
    }

    @Test
    void customFormatsHonouredAndZoneValidated() {
        assertEquals("02-01-2026", ReportMath.formatDateTime(
                Instant.parse("2026-01-01T17:30:00Z"),
                "dd-MM-yyyy", null));
        assertEquals("00:30:00", ReportMath.formatDateTime(
                Instant.parse("2026-01-01T17:30:00Z"),
                "HH:mm:ss", null));
        var validator = new ReportDefinitionValidator();
        var bad = validator.validate(Map.of(
                "schemaVersion", 1, "key", "r4", "name", "R4",
                "locale", "vi-VN", "timezone", "Not/AZone"));
        assertTrue(bad.stream().anyMatch(e -> e.toString()
                .contains("REPORT_TIMEZONE")), bad.toString());
    }
}
