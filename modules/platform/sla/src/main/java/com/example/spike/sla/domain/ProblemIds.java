package com.example.spike.sla.domain;

/**
 * Validation problem ids. The missing* ids match the ones observed on the
 * Enterprise demo validator; invalid* ids are stricter checks this
 * implementation adds (the demo validator accepted bad enum values).
 */
public final class ProblemIds {
    public static final String MISSING_KEY = "missingKey";
    public static final String MISSING_NAME = "missingName";
    public static final String INVALID_SLA_TYPE = "invalidSlaType";
    public static final String INVALID_BUSINESS_CALENDAR_TYPE = "invalidBusinessCalendarType";
    public static final String INVALID_BUSINESS_CALENDAR_VALUE = "invalidBusinessCalendarValue";
    public static final String INVALID_WORKING_WEEK_INTERVALS = "invalidWorkingWeekIntervals";
    public static final String INVALID_TIME_UNIT = "invalidTimeUnit";
    public static final String INVALID_TIME_VALUE = "invalidTimeValue";
    public static final String MISSING_COMPLETION_TIME_CONFIG = "missingCompletionTimeConfig";
    public static final String MISSING_REACTION_TIME_CONFIG = "missingReactionTimeConfig";
    public static final String MISSING_ESCALATION_TIME_VALUE = "missingEscalationTimeValue";
    public static final String INVALID_ESCALATION_TYPE = "invalidEscalationType";
    public static final String INVALID_ESCALATION_RELATIVE_TYPE = "invalidEscalationRelativeType";
    public static final String MISSING_ESCALATION_STEP_ID = "missingEscalationStepId";
    public static final String INVALID_ACTION = "invalidAction";
    public static final String MISSING_ACTION_CONFIG = "missingActionConfig";
    public static final String MISSING_ACTION_PRIORITY_VALUE = "missingActionPriorityValue";
    public static final String MISSING_ACTION_EXPRESSION_VALUE = "missingActionExpressionValue";
    public static final String MISSING_ACTION_VARIABLE_CONFIG = "missingActionVariableConfig";
    public static final String MISSING_ACTION_EMAIL_TO = "missingActionEmailTo";
    public static final String MISSING_ACTION_EMAIL_SUBJECT = "missingActionEmailSubject";
    public static final String MISSING_ACTION_EMAIL_BODY = "missingActionEmailBody";
    public static final String MISSING_ACTION_CONVERSATION_ID = "missingActionConversationId";
    public static final String MISSING_ACTION_CONVERSATION_MESSAGE_TEXT = "missingActionConversationMessageText";
    public static final String INVALID_SUSPEND_ROLE = "invalidSuspendRole";
    public static final String INVALID_SUSPEND_TIME_LIMIT = "invalidSuspendTimeLimit";
    public static final String INVALID_STEP_CONFIG = "invalidStepConfig";
    public static final String DUPLICATE_STEP_ID = "duplicateStepId";
    public static final String INVALID_DEFINITION = "invalidDefinition";
    public static final String INVALID_TIMEZONE = "invalidTimezone";
    // Preview-only problem ids (due-date preview endpoint).
    public static final String INVALID_START_AT = "invalidStartAt";
    public static final String EXPRESSION_DUE_NOT_PREVIEWABLE = "expressionDueNotPreviewable";
    public static final String HOLIDAY_CALENDAR_NOT_FOUND = "holidayCalendarNotFound";

    private ProblemIds() {
    }
}
