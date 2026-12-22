package com.example.spike.sla.multilevel.application;

import java.time.ZoneId;
import java.util.Set;

import com.example.spike.sla.domain.CalendarTypes;
import com.example.spike.sla.domain.HolidayCalendar;
import com.example.spike.sla.domain.SlaException;
import com.example.spike.sla.domain.WorkingSchedule;
import com.example.spike.sla.infrastructure.persistence.HolidayCalendarRepository;
import com.example.spike.sla.multilevel.domain.MlConstants;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Resolves a clock's stored calendar preset / timezone / holiday
 * calendar key to the existing business-calendar machinery
 * (BusinessCalendarEngine + WorkingSchedule presets + tenant holiday
 * calendars). No parallel calendar implementation.
 */
@Component
public class MlCalendarResolver {

    private static final Set<String> PRESETS = CalendarTypes.PRESETS;

    private final HolidayCalendarRepository holidayRepository;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public MlCalendarResolver(HolidayCalendarRepository holidayRepository) {
        this.holidayRepository = holidayRepository;
    }

    public WorkingSchedule schedule(String preset) {
        if (preset == null || preset.isBlank() || CalendarTypes.ALWAYS.equals(preset)) {
            return WorkingSchedule.always();
        }
        if (!PRESETS.contains(preset)) {
            throw new SlaException(MlConstants.ERR_INVALID, 422,
                    "Unknown calendarPreset " + preset + "; expected 24_7 or one of " + PRESETS);
        }
        return WorkingSchedule.preset(preset);
    }

    public String effectivePreset(String preset) {
        return preset == null || preset.isBlank() ? CalendarTypes.ALWAYS : preset;
    }

    public ZoneId zone(String timezone) {
        try {
            return ZoneId.of(timezone == null || timezone.isBlank()
                    ? "Asia/Ho_Chi_Minh" : timezone);
        } catch (RuntimeException e) {
            throw new SlaException(MlConstants.ERR_INVALID, 422,
                    "Unknown timezone " + timezone);
        }
    }

    /** Latest tenant holiday calendar by key; missing key fails closed. */
    public HolidayCalendar holidays(String tenantId, String key) {
        if (key == null || key.isBlank()) {
            return null;
        }
        var entity = holidayRepository
                .findFirstByTenantIdAndCalendarKeyOrderByVersionDesc(tenantId, key)
                .orElseThrow(() -> new SlaException(MlConstants.ERR_CALENDAR_NOT_FOUND, 422,
                        "Holiday calendar " + key + " not found for tenant"));
        try {
            return objectMapper.readValue(entity.getCalendarJson(), HolidayCalendar.class);
        } catch (Exception e) {
            throw new SlaException(MlConstants.ERR_CALENDAR_NOT_FOUND, 500,
                    "Stored holiday calendar cannot be parsed: " + e.getMessage());
        }
    }
}
