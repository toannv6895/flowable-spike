package com.example.spike.sla.domain;

/** Audit event types recorded for SLA instances and definitions. */
public final class AuditEventTypes {
    public static final String CREATED = "CREATED";
    public static final String INITIALIZATION_STEP = "INITIALIZATION_STEP";
    public static final String ASSIGNMENT_STEP = "ASSIGNMENT_STEP";
    public static final String ESCALATION_STEP = "ESCALATION_STEP";
    public static final String COMPLETION_STEP = "COMPLETION_STEP";
    public static final String REACTION = "REACTION";
    public static final String CLAIMED = "CLAIMED";
    public static final String SUSPENDED = "SUSPENDED";
    public static final String RESUMED = "RESUMED";
    public static final String AUTO_RESUMED = "AUTO_RESUMED";
    public static final String REACTION_BREACHED = "REACTION_BREACHED";
    public static final String COMPLETION_BREACHED = "COMPLETION_BREACHED";
    public static final String COMPLETED = "COMPLETED";
    public static final String ACTION_FAILED = "ACTION_FAILED";
    /** Classic<->multilevel suspend/resume/extension sync outcome. */
    public static final String CLOCK_SYNC = "CLOCK_SYNC";
    /** Approved multilevel override extension applied to classic due. */
    public static final String EXTENSION_APPLIED = "EXTENSION_APPLIED";
    /** Pending signal exhausted its replay budget (S5/S6). */
    public static final String PENDING_SIGNAL_FAILED = "PENDING_SIGNAL_FAILED";
    /** Operator requeued a FAILED pending signal (F-QA-5). */
    public static final String PENDING_SIGNAL_REQUEUED = "PENDING_SIGNAL_REQUEUED";
    public static final String EMAIL_SENT = "EMAIL_SENT";
    public static final String EMAIL_QUEUED = "EMAIL_QUEUED";
    public static final String EMAIL_FAILED = "EMAIL_FAILED";
    public static final String SKIPPED_NOT_IMPLEMENTED = "SKIPPED_NOT_IMPLEMENTED";
    public static final String ORG_ROUTING_FALLBACK = "ORG_ROUTING_FALLBACK";
    public static final String ORG_ROUTING_DELEGATED = "ORG_ROUTING_DELEGATED";
    public static final String DEFINITION_DEPLOYED = "DEFINITION_DEPLOYED";
    public static final String DEFINITION_DELETED = "DEFINITION_DELETED";
    public static final String HOLIDAY_CALENDAR_CHANGED = "HOLIDAY_CALENDAR_CHANGED";

    private AuditEventTypes() {
    }
}
