package com.example.spike.sla.domain;

/** Work-list SLA indicator status values (derived, see SlaSummaryService). */
public final class IndicatorStatuses {
    public static final String ON_TRACK = "onTrack";
    public static final String AT_RISK = "atRisk";
    public static final String BREACHED = "breached";
    public static final String SUSPENDED = "suspended";
    public static final String COMPLETED = "completed";

    private IndicatorStatuses() {
    }
}
