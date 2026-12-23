package com.example.spike.sla.domain;

import com.example.spike.sla.api.SlaDefaults;

import java.time.LocalDate;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Tenant holiday calendar (SLA-08, beyond the public Flowable docs).
 * A holiday is either recurring (month/day every year) or one-off (year set).
 * offStart/offEnd ("HH:mm") make it a partial day: the working interval is
 * clipped by the off window; both null means the whole day is off.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record HolidayCalendar(String key, String name, String tenantId, String region,
                              Integer version, List<Holiday> holidays) {

    public String effectiveTenant() {
        return tenantId == null || tenantId.isBlank() ? SlaDefaults.DEFAULT_TENANT : tenantId;
    }

    public List<Holiday> safeHolidays() {
        return holidays == null ? List.of() : holidays;
    }

    public HolidayCalendar withVersion(int newVersion) {
        return new HolidayCalendar(key, name, effectiveTenant(), region, newVersion, holidays);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Holiday(String name, int month, int day, Integer year, Boolean recurring,
                          String offStart, String offEnd) {

        public boolean isRecurring() {
            return Boolean.TRUE.equals(recurring) || year == null;
        }

        public boolean appliesTo(LocalDate date) {
            if (date.getMonthValue() != month || date.getDayOfMonth() != day) {
                return false;
            }
            return isRecurring() || (year != null && year == date.getYear());
        }

        public boolean isFullDay() {
            return (offStart == null || offStart.isBlank()) && (offEnd == null || offEnd.isBlank());
        }
    }
}
