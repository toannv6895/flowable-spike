package com.example.spike.schedule.domain;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Set;

import com.example.spike.schedule.api.ScheduleException;
import net.fortuna.ical4j.model.Recur;

/**
 * Adapter recurrence RRULE (RFC 5545) trên ical4j 4.x (BSD-3-Clause).
 * Đây là nơi duy nhất chạm type ical4j; phần còn lại của module chỉ
 * thấy java.time. Occurrence sinh theo giờ tường local của zone rồi
 * đổi sang UTC: DST gap dời tiến (02:30 không tồn tại thành 03:30),
 * DST overlap lấy offset sớm (chạy một lần) — ngữ nghĩa java.time,
 * chốt trong docs/schedule-calendar-p0-2026-12-25.md.
 */
public final class RecurrenceExpander {

    private static final Set<String> ALLOWED_FREQ = Set.of(
            "MINUTELY", "HOURLY", "DAILY", "WEEKLY", "MONTHLY", "YEARLY");
    public static final int MAX_OCCURRENCES = 500;

    private RecurrenceExpander() {
    }

    /** Kiểm RRULE hợp lệ + FREQ trong allowlist; ném 400 nếu sai. */
    public static void validate(String rrule) {
        parse(rrule);
    }

    private static Recur<ZonedDateTime> parse(String rrule) {
        if (rrule == null || rrule.isBlank() || rrule.length() > 512) {
            throw ScheduleException.invalid("RRULE không hợp lệ");
        }
        String freq = null;
        for (String part : rrule.trim().split(";")) {
            String[] kv = part.split("=", 2);
            if (kv.length == 2 && kv[0].trim().equalsIgnoreCase("FREQ")) {
                freq = kv[1].trim().toUpperCase();
            }
        }
        if (freq == null || !ALLOWED_FREQ.contains(freq)) {
            throw ScheduleException.invalid(
                    "RRULE phải có FREQ thuộc " + ALLOWED_FREQ);
        }
        try {
            return new Recur<>(rrule.trim());
        } catch (RuntimeException e) {
            throw ScheduleException.invalid("RRULE không phân tích được");
        }
    }

    /**
     * Sinh occurrence trong [from, to] (UTC), tối đa
     * {@link #MAX_OCCURRENCES}. DTSTART là giờ tường local trong zone.
     */
    public static List<ZonedDateTime> expand(String rrule,
            LocalDateTime dtstartLocal, ZoneId zone,
            Instant from, Instant to) {
        Recur<ZonedDateTime> recur = parse(rrule);
        ZonedDateTime seed = dtstartLocal.atZone(zone);
        ZonedDateTime periodStart = ZonedDateTime.ofInstant(from, zone);
        ZonedDateTime periodEnd = ZonedDateTime.ofInstant(to, zone);
        List<ZonedDateTime> dates;
        try {
            dates = recur.getDates(seed, periodStart, periodEnd);
        } catch (RuntimeException e) {
            throw ScheduleException.invalid("RRULE không sinh được lịch");
        }
        return dates.stream()
                .filter(d -> !d.toInstant().isBefore(from)
                        && !d.toInstant().isAfter(to))
                .sorted()
                .limit(MAX_OCCURRENCES)
                .toList();
    }
}
