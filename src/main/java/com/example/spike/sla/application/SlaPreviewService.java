package com.example.spike.sla.application;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import com.example.spike.sla.api.PreviewView;
import com.example.spike.sla.domain.HolidayCalendar;
import com.example.spike.sla.domain.ProblemIds;
import com.example.spike.sla.domain.SlaDefaults;
import com.example.spike.sla.domain.SlaDefinition;
import com.example.spike.sla.domain.SlaException;
import com.example.spike.sla.domain.SlaTypes;
import com.example.spike.sla.domain.TimeUnits;
import com.example.spike.sla.domain.WorkingSchedule;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Due-date preview for the SLA editor: validates the (possibly unsaved)
 * definition, then computes reaction/completion dues from a start instant
 * with the same {@link BusinessCalendarEngine} and the tenant's real holiday
 * calendar the runtime uses. Problems are returned, not thrown, and dues
 * that can still be computed are computed despite unrelated problems.
 * Expression-only dues are null with an {@code expressionDueNotPreviewable}
 * problem because expressions evaluate against runtime variables.
 */
@Service
public class SlaPreviewService {

    private final SlaDefinitionService definitionService;
    private final HolidayCalendarService holidayCalendarService;
    private final BusinessCalendarEngine calendarEngine;
    private final SlaRuntimeService runtimeService;
    private final String defaultTimezone;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public SlaPreviewService(SlaDefinitionService definitionService,
                             HolidayCalendarService holidayCalendarService,
                             BusinessCalendarEngine calendarEngine,
                             SlaRuntimeService runtimeService,
                             @Value("${sla.default-timezone:" + SlaDefaults.DEFAULT_TIMEZONE + "}")
                             String defaultTimezone) {
        this.definitionService = definitionService;
        this.holidayCalendarService = holidayCalendarService;
        this.calendarEngine = calendarEngine;
        this.runtimeService = runtimeService;
        this.defaultTimezone = defaultTimezone;
    }

    public PreviewView preview(String tenantId, JsonNode definitionNode, String startAtRaw) {
        List<PreviewView.Problem> problems = new ArrayList<>();
        definitionService.validate(tenantId, definitionNode).forEach(p ->
                problems.add(new PreviewView.Problem(p.problemId(), p.description())));

        Instant startAt = parseStartAt(startAtRaw, problems);
        if (definitionNode == null || !definitionNode.isObject()) {
            return new PreviewView(iso(startAt), null, null, defaultTimezone,
                    null, null, null, problems);
        }
        SlaDefinition definition = parseDefinition(definitionNode, problems);
        if (definition == null) {
            return new PreviewView(iso(startAt), null, null,
                    textOr(definitionNode, "timezone", defaultTimezone),
                    textOr(definitionNode, "businessCalendarType", null),
                    textOr(definitionNode, "businessCalendarValue", null),
                    textOr(definitionNode, "holidayCalendarKey", null), problems);
        }

        String timezone = definition.timezone() == null || definition.timezone().isBlank()
                ? defaultTimezone : definition.timezone().trim();
        ZoneId zone = parseZone(timezone, problems);
        WorkingSchedule schedule = scheduleOf(definition, problems);
        HolidayCalendar holidays = holidaysOf(tenantId, definition, schedule, problems);

        Instant reactionDue = SlaTypes.tracksReaction(definition.effectiveSlaType())
                ? due("reaction", definition.inProgressStartDueDateValue(),
                        definition.inProgressStartDueDateExpression(),
                        definition.inProgressStartDueDateTimeUnit(),
                        startAt, zone, schedule, holidays, problems)
                : null;
        Instant completionDue = SlaTypes.tracksCompletion(definition.effectiveSlaType())
                ? due("completion", definition.completionDueDateValue(),
                        definition.completionDueDateExpression(),
                        definition.completionDueDateTimeUnit(),
                        startAt, zone, schedule, holidays, problems)
                : null;
        return new PreviewView(iso(startAt), iso(reactionDue), iso(completionDue), timezone,
                definition.effectiveCalendarType(), definition.businessCalendarValue(),
                definition.holidayCalendarKey(), problems);
    }

    private Instant due(String kind, String value, String expression, String unit,
                        Instant startAt, ZoneId zone, WorkingSchedule schedule,
                        HolidayCalendar holidays, List<PreviewView.Problem> problems) {
        if (expression != null && !expression.isBlank()) {
            // The runtime prefers the expression over any static value, so a
            // static preview would be wrong even when a value is also set.
            problems.add(new PreviewView.Problem(ProblemIds.EXPRESSION_DUE_NOT_PREVIEWABLE,
                    "The " + kind + " due date is expression-based and is evaluated "
                            + "against runtime variables; it cannot be previewed"));
            return null;
        }
        if (value == null || value.isBlank() || startAt == null || zone == null || schedule == null) {
            return null;
        }
        double amount;
        try {
            amount = Double.parseDouble(value.trim());
        } catch (NumberFormatException e) {
            return null; // validator already reported invalidTimeValue
        }
        if (amount < 0) {
            problems.add(new PreviewView.Problem(ProblemIds.INVALID_TIME_VALUE,
                    "The " + kind + " due date value must not be negative"));
            return null;
        }
        if (unit == null || !TimeUnits.VALUES.contains(unit)) {
            return null; // validator already reported invalidTimeUnit
        }
        return calendarEngine.addWorkingTime(startAt,
                calendarEngine.toDuration(amount, unit, schedule), zone, schedule, holidays);
    }

    private HolidayCalendar holidaysOf(String tenantId, SlaDefinition definition,
                                       WorkingSchedule schedule,
                                       List<PreviewView.Problem> problems) {
        String key = definition.holidayCalendarKey();
        if (key == null || key.isBlank() || schedule == null || schedule.isAlways()) {
            // 24/7 is plain elapsed time and ignores holidays (runtime parity).
            return null;
        }
        HolidayCalendar holidays = holidayCalendarService.find(tenantId, key);
        if (holidays == null) {
            problems.add(new PreviewView.Problem(ProblemIds.HOLIDAY_CALENDAR_NOT_FOUND,
                    "Holiday calendar " + key + " not found in this tenant; "
                            + "preview computed without holidays"));
        }
        return holidays;
    }

    private WorkingSchedule scheduleOf(SlaDefinition definition,
                                       List<PreviewView.Problem> problems) {
        try {
            return runtimeService.scheduleOf(definition);
        } catch (SlaException e) {
            boolean alreadyReported = problems.stream().anyMatch(p ->
                    ProblemIds.INVALID_BUSINESS_CALENDAR_VALUE.equals(p.problemId())
                            || ProblemIds.INVALID_WORKING_WEEK_INTERVALS.equals(p.problemId())
                            || ProblemIds.INVALID_BUSINESS_CALENDAR_TYPE.equals(p.problemId()));
            if (!alreadyReported) {
                problems.add(new PreviewView.Problem(
                        ProblemIds.INVALID_BUSINESS_CALENDAR_VALUE, e.getMessage()));
            }
            return null;
        }
    }

    private ZoneId parseZone(String timezone, List<PreviewView.Problem> problems) {
        try {
            return ZoneId.of(timezone);
        } catch (RuntimeException e) {
            boolean alreadyReported = problems.stream().anyMatch(p ->
                    ProblemIds.INVALID_TIMEZONE.equals(p.problemId()));
            if (!alreadyReported) {
                problems.add(new PreviewView.Problem(ProblemIds.INVALID_TIMEZONE,
                        "timezone must be a valid IANA time zone id: " + timezone));
            }
            return null;
        }
    }

    private SlaDefinition parseDefinition(JsonNode node, List<PreviewView.Problem> problems) {
        try {
            return objectMapper.treeToValue(node, SlaDefinition.class);
        } catch (Exception e) {
            problems.add(new PreviewView.Problem(ProblemIds.INVALID_DEFINITION,
                    "SLA definition cannot be parsed: " + e.getMessage()));
            return null;
        }
    }

    private Instant parseStartAt(String raw, List<PreviewView.Problem> problems) {
        if (raw == null || raw.isBlank()) {
            return Instant.now();
        }
        try {
            return Instant.parse(raw.trim());
        } catch (RuntimeException e) {
            try {
                return OffsetDateTime.parse(raw.trim()).toInstant();
            } catch (RuntimeException ignored) {
                problems.add(new PreviewView.Problem(ProblemIds.INVALID_START_AT,
                        "startAt must be an ISO-8601 instant: " + raw));
                return null;
            }
        }
    }

    private String textOr(JsonNode node, String field, String fallback) {
        JsonNode value = node.get(field);
        return value != null && value.isString() && !value.asString().isBlank()
                ? value.asString() : fallback;
    }

    private String iso(Instant instant) {
        return instant == null ? null : instant.toString();
    }
}
