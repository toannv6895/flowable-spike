package com.example.spike.sla.domain;

import com.example.spike.sla.api.SlaDefaults;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import tools.jackson.databind.JsonNode;

/**
 * Versioned SLA definition document. Field names follow the Enterprise model
 * observed on the demo; actionConfig payloads follow PRD section 5.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SlaDefinition(
        String key,
        String name,
        String description,
        String tenantId,
        Integer version,
        String slaType,
        String businessCalendarType,
        String businessCalendarValue,
        Map<String, List<WorkingInterval>> workingWeekIntervals,
        String holidayCalendarKey,
        String timezone,
        String completionDueDateValue,
        String completionDueDateExpression,
        String completionDueDateTimeUnit,
        String inProgressStartDueDateValue,
        String inProgressStartDueDateExpression,
        String inProgressStartDueDateTimeUnit,
        Boolean inProgressStartOnClaim,
        Boolean suspendAllowed,
        List<String> suspendAllowedRoles,
        SuspendTimeLimit suspendTimeLimitConfig,
        List<Step> initializationDefinitions,
        List<Step> assignmentDefinitions,
        List<EscalationStep> escalationDefinitions,
        List<Step> completionDefinitions) {

    public String effectiveTenant() {
        return tenantId == null || tenantId.isBlank() ? SlaDefaults.DEFAULT_TENANT : tenantId;
    }

    public String effectiveSlaType() {
        return slaType == null || slaType.isBlank() ? SlaTypes.NONE : slaType;
    }

    public String effectiveCalendarType() {
        return businessCalendarType == null || businessCalendarType.isBlank()
                ? CalendarTypes.ALWAYS : businessCalendarType;
    }

    public boolean claimStartsReaction() {
        return Boolean.TRUE.equals(inProgressStartOnClaim);
    }

    public boolean suspendAllowedEffective() {
        return Boolean.TRUE.equals(suspendAllowed);
    }

    public List<String> safeSuspendRoles() {
        return suspendAllowedRoles == null ? List.of() : suspendAllowedRoles;
    }

    public List<Step> safeInitialization() {
        return initializationDefinitions == null ? List.of() : initializationDefinitions;
    }

    public List<Step> safeAssignment() {
        return assignmentDefinitions == null ? List.of() : assignmentDefinitions;
    }

    public List<EscalationStep> safeEscalation() {
        return escalationDefinitions == null ? List.of() : escalationDefinitions;
    }

    public List<Step> safeCompletion() {
        return completionDefinitions == null ? List.of() : completionDefinitions;
    }

    public SlaDefinition withVersion(int newVersion) {
        return new SlaDefinition(key, name, description, effectiveTenant(), newVersion, slaType,
                businessCalendarType, businessCalendarValue, workingWeekIntervals,
                holidayCalendarKey, timezone,
                completionDueDateValue, completionDueDateExpression, completionDueDateTimeUnit,
                inProgressStartDueDateValue, inProgressStartDueDateExpression,
                inProgressStartDueDateTimeUnit, inProgressStartOnClaim, suspendAllowed,
                suspendAllowedRoles, suspendTimeLimitConfig, initializationDefinitions,
                assignmentDefinitions, escalationDefinitions, completionDefinitions);
    }

    /**
     * One working interval within a day ("HH:mm" start/end) for a custom
     * working week: businessCalendarType=working_week plus
     * workingWeekIntervals mapping weekday name to its intervals, for
     * example MONDAY 08:00-12:00 and 13:00-17:00 excluding lunch. When
     * present it takes precedence over the preset in businessCalendarValue.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record WorkingInterval(String start, String end) {
    }

    /** Lifecycle step: initialization, assignment or completion. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Step(String action, String condition, JsonNode actionConfig) {
    }

    /** Escalation step, fired relative to the reaction or completion due date. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record EscalationStep(String stepId, String escalationType, String escalationRelativeType,
                                 String escalationTimeValue, String escalationTimeExpression,
                                 String escalationTimeUnit, String action, String condition,
                                 JsonNode actionConfig) {
        public Step asStep() {
            return new Step(action, condition, actionConfig);
        }
    }

    /** Suspend time limit; type is one of SuspendLimitTypes. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SuspendTimeLimit(String type, String value, String unit) {
    }
}
