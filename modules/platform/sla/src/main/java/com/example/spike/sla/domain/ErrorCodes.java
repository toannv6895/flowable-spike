package com.example.spike.sla.domain;


/** Stable error codes returned by the SLA API. */
public final class ErrorCodes {
    public static final String DEFINITION_NOT_FOUND = "SLA_DEFINITION_NOT_FOUND";
    public static final String DEFINITION_INVALID = "SLA_DEFINITION_INVALID";
    public static final String HOLIDAY_CALENDAR_NOT_FOUND = "SLA_HOLIDAY_CALENDAR_NOT_FOUND";
    public static final String HOLIDAY_CALENDAR_INVALID = "SLA_HOLIDAY_CALENDAR_INVALID";
    public static final String INSTANCE_NOT_FOUND = "SLA_INSTANCE_NOT_FOUND";
    public static final String INSTANCE_STATE_INVALID = "SLA_INSTANCE_STATE_INVALID";
    public static final String FORBIDDEN = "SLA_FORBIDDEN";
    public static final String SUSPEND_NOT_ALLOWED = "SLA_SUSPEND_NOT_ALLOWED";
    public static final String CUSTOM_CALENDAR_NOT_FOUND = "SLA_CUSTOM_CALENDAR_NOT_FOUND";
    public static final String EXPRESSION_INVALID = "SLA_EXPRESSION_INVALID";
    public static final String PENDING_SIGNAL_NOT_FOUND = "SLA_PENDING_SIGNAL_NOT_FOUND";
    public static final String PENDING_SIGNAL_STATE_INVALID = "SLA_PENDING_SIGNAL_STATE_INVALID";

    private ErrorCodes() {
    }
}
