package com.example.spike.schedule.domain;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;

/** Chính sách thuần: misfire, cutoff, adjust theo calendar, backoff. */
public final class SchedulePolicies {

    public enum Misfire { SKIP, FIRE_ONCE, FIRE_ALL_CAPPED }
    public enum Adjust { NONE, NEXT_WORKING, SKIP }
    public enum Cutoff { NONE, SHIFT_NEXT_WORKING_DAY, SKIP }

    private SchedulePolicies() {
    }

    /**
     * Lọc occurrence đã quá hạn (misfire) khi materialize/dispatch:
     * SKIP bỏ hết phần quá hạn, FIRE_ONCE giữ lần mới nhất,
     * FIRE_ALL_CAPPED giữ tối đa {@code cap} lần mới nhất. Occurrence
     * chưa tới hạn luôn giữ.
     */
    public static List<ZonedDateTime> applyMisfire(
            List<ZonedDateTime> occurrences, Instant now,
            Duration threshold, Misfire policy, int cap) {
        Instant cutoff = now.minus(threshold);
        List<ZonedDateTime> late = occurrences.stream()
                .filter(o -> o.toInstant().isBefore(cutoff)).toList();
        List<ZonedDateTime> fresh = occurrences.stream()
                .filter(o -> !o.toInstant().isBefore(cutoff)).toList();
        List<ZonedDateTime> keptLate = switch (policy) {
            case SKIP -> List.of();
            case FIRE_ONCE -> late.isEmpty() ? List.of()
                    : List.of(late.get(late.size() - 1));
            case FIRE_ALL_CAPPED -> late.subList(
                    Math.max(0, late.size() - Math.max(1, cap)),
                    late.size());
        };
        return java.util.stream.Stream.concat(keptLate.stream(),
                fresh.stream()).sorted().toList();
    }

    /** Điều chỉnh một occurrence theo calendar + cutoff. Rỗng = bỏ. */
    public static Optional<ZonedDateTime> adjust(ZonedDateTime occurrence,
            WorkingCalendar calendar, Adjust adjust,
            LocalTime cutoffTime, Cutoff cutoffPolicy) {
        ZonedDateTime result = occurrence;
        if (cutoffTime != null && cutoffPolicy != Cutoff.NONE
                && result.toLocalTime().isAfter(cutoffTime)) {
            if (cutoffPolicy == Cutoff.SKIP) {
                return Optional.empty();
            }
            result = result.plusDays(1);
            if (calendar != null) {
                Optional<ZonedDateTime> next =
                        calendar.nextWorkingStart(result);
                if (next.isEmpty()) {
                    return Optional.empty();
                }
                // Giữ giờ tường gốc vào ngày làm việc kế tiếp.
                result = ZonedDateTime.of(next.get().toLocalDate(),
                        occurrence.toLocalTime(), result.getZone());
            }
        }
        if (calendar != null && adjust != Adjust.NONE
                && !calendar.isWorking(result)) {
            if (adjust == Adjust.SKIP) {
                return Optional.empty();
            }
            return calendar.nextWorkingStart(result);
        }
        return Optional.of(result);
    }

    /** Backoff mũ + jitter tất định theo idempotency key. */
    public static Duration backoff(int attempt, String idempotencyKey) {
        long baseSeconds = Math.min(3600L,
                30L << Math.min(7, Math.max(0, attempt - 1)));
        long jitter = Math.floorMod(
                idempotencyKey == null ? 0 : idempotencyKey.hashCode(),
                15);
        return Duration.ofSeconds(baseSeconds + jitter);
    }
}
