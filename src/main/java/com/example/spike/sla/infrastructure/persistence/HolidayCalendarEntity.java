package com.example.spike.sla.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

@Entity
@Table(name = "sla_holiday_calendar",
        uniqueConstraints = @UniqueConstraint(columnNames = {"tenant_id", "calendar_key", "version"}))
public class HolidayCalendarEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(name = "calendar_key", nullable = false)
    private String calendarKey;

    @Column(nullable = false)
    private int version;

    @Column(name = "calendar_json", nullable = false, length = 100000)
    private String calendarJson;

    @Column(nullable = false)
    private Instant updatedAt = Instant.now();

    public HolidayCalendarEntity() {
    }

    public HolidayCalendarEntity(String tenantId, String calendarKey, int version, String calendarJson) {
        this.tenantId = tenantId;
        this.calendarKey = calendarKey;
        this.version = version;
        this.calendarJson = calendarJson;
    }

    public String getCalendarKey() {
        return calendarKey;
    }

    public int getVersion() {
        return version;
    }

    public String getCalendarJson() {
        return calendarJson;
    }
}
