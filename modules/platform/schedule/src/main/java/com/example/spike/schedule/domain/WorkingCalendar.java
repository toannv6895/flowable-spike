package com.example.spike.schedule.domain;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Lịch giờ làm việc generic: cửa sổ theo thứ trong tuần, ngày lễ,
 * ngoại lệ theo ngày (rỗng = nghỉ, có cửa sổ = giờ đặc biệt).
 * Business-blind: không biết nghiệp vụ nào.
 */
public record WorkingCalendar(String key, String name, ZoneId zone,
        Map<DayOfWeek, List<Window>> weekly, Set<LocalDate> holidays,
        Map<LocalDate, List<Window>> exceptions) {

    public record Window(LocalTime start, LocalTime end) {
        public Window {
            if (start == null || end == null || !end.isAfter(start)) {
                throw new IllegalArgumentException(
                        "Cửa sổ giờ làm việc phải có end sau start");
            }
        }
        boolean contains(LocalTime time) {
            return !time.isBefore(start) && time.isBefore(end);
        }
    }

    public List<Window> windowsOn(LocalDate date) {
        if (exceptions != null && exceptions.containsKey(date)) {
            return exceptions.get(date);
        }
        if (holidays != null && holidays.contains(date)) {
            return List.of();
        }
        return weekly == null ? List.of()
                : weekly.getOrDefault(date.getDayOfWeek(), List.of());
    }

    public boolean isWorking(ZonedDateTime moment) {
        ZonedDateTime local = moment.withZoneSameInstant(zone);
        return windowsOn(local.toLocalDate()).stream()
                .anyMatch(w -> w.contains(local.toLocalTime()));
    }

    /**
     * Đầu giờ làm việc kế tiếp tại hoặc sau {@code moment}; quét tối
     * đa 370 ngày để không lặp vô hạn với lịch rỗng.
     */
    public Optional<ZonedDateTime> nextWorkingStart(ZonedDateTime moment) {
        ZonedDateTime local = moment.withZoneSameInstant(zone);
        for (int day = 0; day < 370; day++) {
            LocalDate date = local.toLocalDate().plusDays(day);
            for (Window w : windowsOn(date)) {
                ZonedDateTime start = ZonedDateTime.of(date, w.start(), zone);
                ZonedDateTime end = ZonedDateTime.of(date, w.end(), zone);
                if (local.isBefore(start)) {
                    return Optional.of(start);
                }
                if (!local.isBefore(start) && local.isBefore(end)) {
                    return Optional.of(local);
                }
            }
        }
        return Optional.empty();
    }
}
