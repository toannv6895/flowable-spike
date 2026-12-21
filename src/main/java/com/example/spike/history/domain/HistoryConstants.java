package com.example.spike.history.domain;

import java.util.Set;

/**
 * Historic activity/plan-item, DMN decision audit, per-model history
 * level and housekeeping/retention (audit-event gap batch D,
 * docs/audit-event-gap-demo-2026-12-19.md). Provenance: history tab
 * with plan item/activity + decisions (DMN auditdata) [bundle];
 * history level none/instance/task/activity/audit/full per model and
 * housekeeping deleting completed instances with audit/document/
 * comment/index, history cleaning cron default 365 days [docs].
 */
public final class HistoryConstants {

    public static final String DEFAULT_TENANT = "default";

    public static final String ERR_NOT_FOUND = "HISTORY_NOT_FOUND";
    public static final String ERR_FORBIDDEN = "HISTORY_FORBIDDEN";
    public static final String ERR_INVALID = "HISTORY_INVALID";
    public static final String ERR_CONFLICT = "HISTORY_CONFLICT";

    /** Model kinds carrying a per-model history level. */
    public static final String KIND_BPMN = "bpmn";
    public static final String KIND_CMMN = "cmmn";
    public static final Set<String> MODEL_KINDS =
            Set.of(KIND_BPMN, KIND_CMMN);

    /** Engine HistoryLevel keys (none..full), Enterprise order. */
    public static final Set<String> HISTORY_LEVELS = Set.of(
            "none", "instance", "task", "activity", "audit", "full");

    /** Decision audit sources. */
    public static final String SOURCE_DECISION_SERVICE = "decisionService";
    public static final String SOURCE_DMN_EVALUATE = "dmnEvaluate";
    public static final String SOURCE_ENGINE = "engine";

    /** Housekeeping run lifecycle. */
    public static final String RUN_RUNNING = "RUNNING";
    public static final String RUN_COMPLETED = "COMPLETED";
    public static final String RUN_FAILED = "FAILED";
    public static final String RUN_STOPPED = "STOPPED";
    /** Run-status filter vocabulary; unknown values are 400. */
    public static final Set<String> RUN_STATUSES = Set.of(
            RUN_RUNNING, RUN_COMPLETED, RUN_FAILED, RUN_STOPPED);
    /** Manual-run wizard scope [docs: Process or Case]. */
    public static final String SCOPE_ALL = "all";
    public static final String SCOPE_PROCESS = "process";
    public static final String SCOPE_CASE = "case";
    public static final Set<String> HOUSEKEEPING_SCOPES =
            Set.of(SCOPE_ALL, SCOPE_PROCESS, SCOPE_CASE);
    public static final int DEFAULT_BATCH_SIZE = 100;
    public static final int PREVIEW_SAMPLE_SIZE = 10;
    public static final String TRIGGER_MANUAL = "manual";
    public static final String TRIGGER_SCHEDULED = "scheduled";

    public static final int DEFAULT_RETENTION_DAYS = 365;
    /** Minimum retention: 0 would make everything eligible now. */
    public static final int MIN_RETENTION_DAYS = 1;
    public static final int MAX_RETENTION_DAYS = 3650;
    public static final int MAX_PAGE_SIZE = 200;
    public static final int DEFAULT_PAGE_SIZE = 50;
    /** Cap on one housekeeping run so a manual run stays bounded. */
    public static final int MAX_INSTANCES_PER_RUN = 500;

    private HistoryConstants() {
    }

    public static String effectiveTenant(String tenantId) {
        return tenantId == null || tenantId.isBlank()
                ? DEFAULT_TENANT : tenantId.trim();
    }

    /** Blank engine tenant reads as the default tenant (Work rule). */
    public static boolean tenantMatches(String tenant, String engineTenant) {
        return effectiveTenant(tenant)
                .equals(effectiveTenant(engineTenant));
    }
}
