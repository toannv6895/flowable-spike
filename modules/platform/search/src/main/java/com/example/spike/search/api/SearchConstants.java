package com.example.spike.search.api;

import java.time.ZoneId;
import java.util.Set;

/**
 * Search index + Reports vocabulary. Report keys are the six observed
 * on the demo [observed-demo 2026-12-18]; the index itself is an
 * own-decision DB read-model (no Quickwit/Elasticsearch/OpenSearch)
 * pending Olivia's engine choice, behind {@code SearchIndexPort}.
 */
public final class SearchConstants {

    public static final String DEFAULT_TENANT = "default";

    public static final String TYPE_CASE = "case";
    public static final String TYPE_PROCESS = "process";
    public static final String TYPE_TASK = "task";
    public static final Set<String> ITEM_TYPES =
            Set.of(TYPE_CASE, TYPE_PROCESS, TYPE_TASK);

    public static final String STATUS_RUNNING = "running";
    public static final String STATUS_SUSPENDED = "suspended";
    public static final String STATUS_COMPLETED = "completed";
    public static final String STATUS_TERMINATED = "terminated";
    public static final String STATUS_DELETED = "deleted";
    public static final String STATUS_ASSIGNED = "assigned";
    public static final String STATUS_UNASSIGNED = "unassigned";

    public static final String REL_CANDIDATE_USER = "candidate_user";
    public static final String REL_CANDIDATE_GROUP = "candidate_group";
    public static final String REL_PARTICIPANT = "participant";
    public static final String REL_WATCHER = "watcher";

    /** Demo report library keys [observed-demo 2026-12-18]. */
    public static final String REPORT_CASE_COUNT = "case-instance-count";
    public static final String REPORT_CASE_INSTANCES = "case-instances";
    public static final String REPORT_PROCESS_COUNT =
            "process-instance-count";
    public static final String REPORT_PROCESS_INSTANCES =
            "process-instances";
    public static final String REPORT_HEAT_MAP = "heat-map";
    public static final String REPORT_HUMAN_TASKS = "human-tasks";
    public static final Set<String> REPORT_KEYS = Set.of(
            REPORT_CASE_COUNT, REPORT_CASE_INSTANCES,
            REPORT_PROCESS_COUNT, REPORT_PROCESS_INSTANCES,
            REPORT_HEAT_MAP, REPORT_HUMAN_TASKS);

    public static final Set<String> GROUP_BY = Set.of(
            "definition", "state", "status", "assignee", "day", "week",
            "type");
    public static final Set<String> BUCKETS = Set.of("day", "week");

    public static final int DEFAULT_PAGE_SIZE = 50;
    public static final int MAX_PAGE_SIZE = 200;
    /** Heat-map column cap; wider ranges must narrow or bucket weekly. */
    public static final int MAX_HEAT_COLUMNS = 366;
    /** Heat-map row cap; cells are rows x columns, so both are capped. */
    public static final int MAX_HEAT_ROWS = 200;
    /** Configured scalar variables kept per item (default: none). */
    public static final int MAX_EXTRACTED_VARIABLES = 100;
    /** Free-text query caps: each token becomes a LIKE condition. */
    public static final int MAX_QUERY_LENGTH = 256;
    public static final int MAX_QUERY_TOKENS = 16;
    /** Business timezone for day/week buckets and date-only bounds. */
    public static final ZoneId BUSINESS_ZONE =
            ZoneId.of("Asia/Ho_Chi_Minh");
    /** Index state on read responses: no read path rebuilds inline. */
    public static final String INDEX_READY = "READY";
    public static final String INDEX_EMPTY = "EMPTY";
    public static final String INDEX_STALE = "STALE";
    public static final int MAX_SEARCH_TEXT_LENGTH = 8000;

    public static final String JOB_RUNNING = "running";
    public static final String JOB_COMPLETED = "completed";
    public static final String JOB_FAILED = "failed";

    public static final String ERR_INVALID = "SEARCH_INVALID";
    public static final String ERR_NOT_FOUND = "SEARCH_NOT_FOUND";
    public static final String ERR_REPORT_INVALID =
            "SEARCH_REPORT_INVALID";
    public static final String ERR_REPORT_NOT_FOUND =
            "SEARCH_REPORT_NOT_FOUND";

    private SearchConstants() {
    }
}
