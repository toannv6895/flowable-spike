package com.example.spike.sla.api;

/** SLA REST paths (PRD section 8). */
public final class ApiPaths {
    public static final String BASE = "/api/sla";
    public static final String DEFINITIONS = "/definitions";
    public static final String DEFINITION = "/definitions/{key}";
    public static final String DEFINITION_VERSIONS = "/definitions/{key}/versions";
    public static final String DEFINITION_VALIDATE = "/definitions/{key}/validate";
    public static final String DEFINITION_PREVIEW = "/definitions/{key}/preview";
    public static final String INSTANCES = "/instances";
    public static final String INSTANCE_START_PROGRESS = "/instances/{id}/start-progress";
    public static final String INSTANCE_SUSPEND = "/instances/{id}/suspend";
    public static final String INSTANCE_RESUME = "/instances/{id}/resume";
    public static final String AUDIT_INSTANCES = "/audit-instances";
    public static final String DASHBOARD = "/dashboard";
    public static final String HOLIDAY_CALENDARS = "/holiday-calendars";
    public static final String HOLIDAY_CALENDAR = "/holiday-calendars/{key}";
    public static final String HOLIDAY_CALENDAR_IMPORT = "/holiday-calendars/{key}/import";
    /** FAILED pending signals for the operator surface (F-QA-5 UI). */
    public static final String PENDING_SIGNALS = "/pending-signals";
    /** Operator requeue of a FAILED pending signal (F-QA-5). */
    public static final String PENDING_SIGNAL_REQUEUE = "/pending-signals/{id}/requeue";

    private ApiPaths() {
    }
}
