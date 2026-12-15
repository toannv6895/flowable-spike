package com.example.spike.sla.application;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.sla.domain.AuditEventTypes;
import com.example.spike.sla.domain.ErrorCodes;
import com.example.spike.sla.domain.HolidayCalendar;
import com.example.spike.sla.domain.SlaDefaults;
import com.example.spike.sla.domain.SlaException;
import com.example.spike.sla.infrastructure.persistence.HolidayCalendarEntity;
import com.example.spike.sla.infrastructure.persistence.HolidayCalendarRepository;
import com.example.spike.sla.infrastructure.persistence.SlaAuditEntity;
import com.example.spike.sla.infrastructure.persistence.SlaAuditRepository;
import tools.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Tenant holiday calendars (SLA-08): versioned CRUD plus CSV/JSON import.
 * Changing a calendar only affects due dates computed afterwards; running
 * instances keep their committed due dates (PRD decision 2).
 */
@Service
public class HolidayCalendarService {

    private final HolidayCalendarRepository repository;
    private final SlaAuditRepository auditRepository;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public HolidayCalendarService(HolidayCalendarRepository repository, SlaAuditRepository auditRepository) {
        this.repository = repository;
        this.auditRepository = auditRepository;
    }

    @Transactional
    public HolidayCalendar save(String tenantId, HolidayCalendar calendar, String actor) {
        validate(calendar);
        String tenant = tenantId == null || tenantId.isBlank() ? calendar.effectiveTenant() : tenantId;
        int nextVersion = repository
                .findFirstByTenantIdAndCalendarKeyOrderByVersionDesc(tenant, calendar.key())
                .map(e -> e.getVersion() + 1)
                .orElse(1);
        HolidayCalendar versioned = new HolidayCalendar(calendar.key(), calendar.name(), tenant,
                calendar.region(), nextVersion, calendar.safeHolidays());
        repository.save(new HolidayCalendarEntity(tenant, calendar.key(), nextVersion, toJson(versioned)));
        auditRepository.save(new SlaAuditEntity(tenant, null,
                AuditEventTypes.HOLIDAY_CALENDAR_CHANGED, actor,
                calendar.key() + " v" + nextVersion));
        return versioned;
    }

    public HolidayCalendar getRequired(String tenantId, String key) {
        String tenant = effectiveTenant(tenantId);
        return repository.findFirstByTenantIdAndCalendarKeyOrderByVersionDesc(tenant, key)
                .map(e -> fromJson(e.getCalendarJson()))
                .orElseThrow(() -> new SlaException(ErrorCodes.HOLIDAY_CALENDAR_NOT_FOUND, 404,
                        "Holiday calendar " + key + " not found in tenant " + tenant));
    }

    /** Returns null when no calendar is configured; used by due-date computation. */
    public HolidayCalendar find(String tenantId, String key) {
        if (key == null || key.isBlank()) {
            return null;
        }
        return repository.findFirstByTenantIdAndCalendarKeyOrderByVersionDesc(effectiveTenant(tenantId), key)
                .map(e -> fromJson(e.getCalendarJson()))
                .orElse(null);
    }

    public List<HolidayCalendar> list(String tenantId) {
        Map<String, HolidayCalendar> latest = new LinkedHashMap<>();
        repository.findByTenantIdOrderByCalendarKeyAscVersionDesc(effectiveTenant(tenantId)).stream()
                .sorted(Comparator.comparingInt(HolidayCalendarEntity::getVersion))
                .forEach(e -> latest.put(e.getCalendarKey(), fromJson(e.getCalendarJson())));
        return List.copyOf(latest.values());
    }

    @Transactional
    public void delete(String tenantId, String key) {
        repository.deleteByTenantIdAndCalendarKey(effectiveTenant(tenantId), key);
    }

    /**
     * Imports holidays into a calendar, replacing its holiday list.
     * CSV rows: name,month,day,year,recurring,offStart,offEnd (header optional,
     * empty year/off times allowed). JSON: array of holiday objects.
     */
    @Transactional
    public HolidayCalendar importHolidays(String tenantId, String key, String format, String content,
                                          String actor) {
        List<HolidayCalendar.Holiday> holidays = "csv".equalsIgnoreCase(format)
                ? parseCsv(content) : parseJson(content);
        HolidayCalendar existing = find(tenantId, key);
        HolidayCalendar calendar = new HolidayCalendar(key,
                existing == null ? key : existing.name(),
                effectiveTenant(tenantId),
                existing == null ? null : existing.region(), 0, holidays);
        return save(tenantId, calendar, actor);
    }

    private List<HolidayCalendar.Holiday> parseCsv(String content) {
        List<HolidayCalendar.Holiday> holidays = new ArrayList<>();
        if (content == null) {
            return holidays;
        }
        for (String line : content.split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.toLowerCase().startsWith("name,")) {
                continue;
            }
            String[] parts = trimmed.split(",", -1);
            if (parts.length < 3) {
                throw invalid("CSV holiday row needs at least name,month,day: " + trimmed);
            }
            try {
                holidays.add(new HolidayCalendar.Holiday(
                        parts[0].trim(),
                        Integer.parseInt(parts[1].trim()),
                        Integer.parseInt(parts[2].trim()),
                        parts.length > 3 && !parts[3].isBlank() ? Integer.valueOf(parts[3].trim()) : null,
                        parts.length > 4 && !parts[4].isBlank() ? Boolean.valueOf(parts[4].trim()) : null,
                        parts.length > 5 && !parts[5].isBlank() ? parts[5].trim() : null,
                        parts.length > 6 && !parts[6].isBlank() ? parts[6].trim() : null));
            } catch (NumberFormatException e) {
                throw invalid("Invalid CSV holiday row: " + trimmed);
            }
        }
        return holidays;
    }

    private List<HolidayCalendar.Holiday> parseJson(String content) {
        try {
            HolidayCalendar.Holiday[] parsed = objectMapper.readValue(
                    content == null ? "[]" : content, HolidayCalendar.Holiday[].class);
            return List.of(parsed);
        } catch (Exception e) {
            throw invalid("Invalid JSON holiday list: " + e.getMessage());
        }
    }

    private void validate(HolidayCalendar calendar) {
        if (calendar == null || calendar.key() == null || calendar.key().isBlank()) {
            throw invalid("Holiday calendar key is required");
        }
        for (HolidayCalendar.Holiday holiday : calendar.safeHolidays()) {
            if (holiday.month() < 1 || holiday.month() > 12 || holiday.day() < 1 || holiday.day() > 31) {
                throw invalid("Holiday month/day out of range: " + holiday.name());
            }
            validateTime(holiday.offStart());
            validateTime(holiday.offEnd());
        }
    }

    private void validateTime(String value) {
        if (value == null || value.isBlank()) {
            return;
        }
        try {
            LocalTime.parse(value.trim());
        } catch (Exception e) {
            throw invalid("Holiday off time must be HH:mm: " + value);
        }
    }

    private SlaException invalid(String message) {
        return new SlaException(ErrorCodes.HOLIDAY_CALENDAR_INVALID, 400, message);
    }

    private String effectiveTenant(String tenantId) {
        return tenantId == null || tenantId.isBlank() ? SlaDefaults.DEFAULT_TENANT : tenantId;
    }

    private HolidayCalendar fromJson(String json) {
        try {
            return objectMapper.readValue(json, HolidayCalendar.class);
        } catch (Exception e) {
            throw new SlaException(ErrorCodes.HOLIDAY_CALENDAR_INVALID, 500,
                    "Stored holiday calendar cannot be parsed: " + e.getMessage());
        }
    }

    private String toJson(HolidayCalendar calendar) {
        try {
            return objectMapper.writeValueAsString(calendar);
        } catch (Exception e) {
            throw new SlaException(ErrorCodes.HOLIDAY_CALENDAR_INVALID, 500,
                    "Holiday calendar cannot be serialized: " + e.getMessage());
        }
    }
}
