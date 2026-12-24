package com.example.spike.sla.shadow;

import java.time.Instant;
import java.util.List;

import com.example.spike.sla.domain.CalendarTypes;
import com.example.spike.sla.domain.HolidayCalendar;

/**
 * Deterministic differential corpus: named personas replayed through
 * both clock cores. All instants are fixed (2026-12-14 is a Monday);
 * Asia/Ho_Chi_Minh is UTC+7 with no DST, America/New_York exercises
 * the DST spring-forward. The corpus is data, not logic: adding a
 * persona is adding a row, and the runner aggregates divergence
 * metrics over exactly these rows so runs are comparable.
 */
public final class ShadowCorpus {

    /** One pause window [start, end). */
    public record Pause(Instant start, Instant end) {
    }

    /**
     * One persona scenario: clock opens at {@code startAt} with a
     * deadline budget, then pauses in order. {@code regulatorMinutes}
     * is ML-only (classic has no regulator clock); the runner reports
     * whether pauses push the ML deadline past the frozen regulator.
     */
    public record Scenario(String persona, String name, String preset,
                           String timezone, Instant startAt,
                           long deadlineMinutes, Long regulatorMinutes,
                           HolidayCalendar holidays, List<Pause> pauses) {
    }

    private static Instant at(String iso) {
        return Instant.parse(iso);
    }

    private static Pause pause(String start, String end) {
        return new Pause(at(start), at(end));
    }

    private static final HolidayCalendar TET = new HolidayCalendar(
            "shadow-tet", "Shadow Tet", "shadow", "VN", 1,
            List.of(new HolidayCalendar.Holiday("Tet", 12, 16, 2026,
                    false, null, null),
                    new HolidayCalendar.Holiday("Half day", 12, 17, 2026,
                            false, "12:00", "17:00")));

    public static List<Scenario> scenarios() {
        String vn = "Asia/Ho_Chi_Minh";
        return List.of(
                // Office worker, standard Mon-Fri 08-17 VN, short pause.
                new Scenario("van-phong", "pause-trong-gio",
                        CalendarTypes.PRESET_STANDARD, vn,
                        at("2026-12-14T01:00:00Z"), 540, null, null,
                        List.of(pause("2026-12-14T03:00:00Z",
                                "2026-12-14T04:00:00Z"))),
                // Pause spanning the weekend.
                new Scenario("van-phong", "pause-qua-cuoi-tuan",
                        CalendarTypes.PRESET_STANDARD, vn,
                        at("2026-12-18T01:00:00Z"), 1080, null, null,
                        List.of(pause("2026-12-18T08:00:00Z",
                                "2026-12-21T02:00:00Z"))),
                // Pause entirely outside working hours (night).
                new Scenario("van-phong", "pause-ngoai-gio",
                        CalendarTypes.PRESET_STANDARD, vn,
                        at("2026-12-14T01:00:00Z"), 1080, null, null,
                        List.of(pause("2026-12-14T15:00:00Z",
                                "2026-12-14T23:00:00Z"))),
                // Pause starts after the deadline already breached.
                new Scenario("van-phong", "pause-sau-breach",
                        CalendarTypes.PRESET_STANDARD, vn,
                        at("2026-12-14T01:00:00Z"), 240, null, null,
                        List.of(pause("2026-12-14T08:00:00Z",
                                "2026-12-15T03:00:00Z"))),
                // Three short pauses: classic +1s accumulates.
                new Scenario("van-phong", "ba-lan-pause-ngan",
                        CalendarTypes.PRESET_STANDARD, vn,
                        at("2026-12-14T01:00:00Z"), 540, null, null,
                        List.of(pause("2026-12-14T02:00:00Z",
                                        "2026-12-14T02:30:00Z"),
                                pause("2026-12-14T04:00:00Z",
                                        "2026-12-14T04:30:00Z"),
                                pause("2026-12-14T06:00:00Z",
                                        "2026-12-14T06:30:00Z"))),
                // 24/7 operations desk.
                new Scenario("truc-24-7", "pause-dem",
                        CalendarTypes.ALWAYS, vn,
                        at("2026-12-14T01:00:00Z"), 720, null, null,
                        List.of(pause("2026-12-14T10:00:00Z",
                                "2026-12-14T13:00:00Z"))),
                // 24/7, pause after breach.
                new Scenario("truc-24-7", "pause-sau-breach",
                        CalendarTypes.ALWAYS, vn,
                        at("2026-12-14T01:00:00Z"), 120, null, null,
                        List.of(pause("2026-12-14T05:00:00Z",
                                "2026-12-14T09:00:00Z"))),
                // Saturday-working team (plus preset).
                new Scenario("lam-thu-bay", "pause-thu-bay",
                        CalendarTypes.PRESET_PLUS, vn,
                        at("2026-12-18T01:00:00Z"), 1080, null, null,
                        List.of(pause("2026-12-19T02:00:00Z",
                                "2026-12-19T05:00:00Z"))),
                // Extended hours 07-19.
                new Scenario("ca-mo-rong", "pause-sang-som",
                        CalendarTypes.PRESET_EXTENDED, vn,
                        at("2026-12-14T00:00:00Z"), 720, null, null,
                        List.of(pause("2026-12-14T01:00:00Z",
                                "2026-12-14T03:00:00Z"))),
                // Holiday calendar: full-day + partial-day clipping.
                new Scenario("nghi-le", "pause-qua-ngay-le",
                        CalendarTypes.PRESET_STANDARD, vn,
                        at("2026-12-15T01:00:00Z"), 1080, null, TET,
                        List.of(pause("2026-12-15T08:00:00Z",
                                "2026-12-17T03:00:00Z"))),
                // Regulator deadline frozen while internal deadline shifts.
                new Scenario("co-quan-quan-ly", "regulator-dong-bang",
                        CalendarTypes.PRESET_STANDARD, vn,
                        at("2026-12-14T01:00:00Z"), 540, 600L, null,
                        List.of(pause("2026-12-14T03:00:00Z",
                                "2026-12-15T03:00:00Z"))),
                // DST spring-forward weekend, America/New_York 2026-03-08.
                new Scenario("mui-gio-dst", "pause-qua-dst",
                        CalendarTypes.PRESET_STANDARD, "America/New_York",
                        at("2026-03-06T14:00:00Z"), 1080, null, null,
                        List.of(pause("2026-03-06T20:00:00Z",
                                "2026-03-09T15:00:00Z"))),
                // No pause at all: cores must agree exactly.
                new Scenario("van-phong", "khong-pause",
                        CalendarTypes.PRESET_STANDARD, vn,
                        at("2026-12-14T01:00:00Z"), 540, null, null,
                        List.of()),
                // Pause ending exactly at the deadline.
                new Scenario("van-phong", "pause-ket-thuc-dung-han",
                        CalendarTypes.PRESET_STANDARD, vn,
                        at("2026-12-14T01:00:00Z"), 540, null, null,
                        List.of(pause("2026-12-14T08:00:00Z",
                                "2026-12-14T10:00:00Z"))));
    }

    private ShadowCorpus() {
    }
}
