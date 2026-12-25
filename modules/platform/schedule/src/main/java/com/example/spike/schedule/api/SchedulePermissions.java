package com.example.spike.schedule.api;

/** Hằng permission schedule (module:resource:action). */
public final class SchedulePermissions {
    public static final String CALENDAR_VIEW = "schedule:calendar:view";
    public static final String CALENDAR_UPDATE = "schedule:calendar:update";
    public static final String CALENDAR_DELETE = "schedule:calendar:delete";
    public static final String SCHEDULE_VIEW = "schedule:schedule:view";
    public static final String SCHEDULE_UPDATE = "schedule:schedule:update";
    public static final String SCHEDULE_DELETE = "schedule:schedule:delete";
    public static final String SCHEDULE_RUN = "schedule:schedule:run";

    private SchedulePermissions() {
    }
}
