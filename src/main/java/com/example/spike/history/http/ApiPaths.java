package com.example.spike.history.http;

/**
 * History/housekeeping REST paths (batch D). Work history tab +
 * decisions tab under the Work gate; housekeeping + domain-event
 * trend under the Hub gate; per-model history level under the
 * Design gate.
 */
public final class ApiPaths {

    public static final String PROCESS_ACTIVITIES =
            "/api/work/process-instances/{id}/history/activities";
    public static final String PROCESS_VARIABLES =
            "/api/work/process-instances/{id}/history/variables";
    public static final String CASE_PLAN_ITEMS =
            "/api/work/case-instances/{id}/history/plan-items";
    public static final String CASE_VARIABLES =
            "/api/work/case-instances/{id}/history/variables";
    public static final String DECISIONS = "/api/work/decisions";
    public static final String DECISION = DECISIONS + "/{id}";


    public static final String HISTORY_LEVEL_CONFIGS =
            "/api/design/history-level-configs";
    public static final String HISTORY_LEVEL_CONFIG =
            HISTORY_LEVEL_CONFIGS + "/{kind}/{key}";

    private ApiPaths() {
    }
}
