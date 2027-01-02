package com.example.spike.form.domain;

import java.util.Set;

/**
 * Grid backend contract constants (2026-12-25): server grouping /
 * aggregate, Excel header-filter values, filter-builder tree, keyset
 * cursor, selection across pages, export, batch edit, tree grid,
 * pivot and presence. All limits are hard caps: exceeding one is a
 * 400, never a silent truncation of the result the caller asked for
 * (except header values / selection keys, which report truncation).
 */
public final class GridTypes {

    // ---- aggregate functions ----
    public static final String FN_COUNT = "count";
    public static final String FN_SUM = "sum";
    public static final String FN_AVG = "avg";
    public static final String FN_MIN = "min";
    public static final String FN_MAX = "max";
    public static final String FN_COUNT_DISTINCT = "countDistinct";
    public static final Set<String> AGGREGATE_FUNCTIONS = Set.of(
            FN_COUNT, FN_SUM, FN_AVG, FN_MIN, FN_MAX, FN_COUNT_DISTINCT);

    // ---- limits ----
    public static final int MAX_GROUP_FIELDS = 3;
    public static final int MAX_AGGREGATES = 10;
    public static final int MAX_GROUPS = 1000;
    public static final int MAX_HEADER_VALUES = 500;
    public static final int DEFAULT_HEADER_VALUES = 100;
    public static final int MAX_PIVOT_ROW_FIELDS = 3;
    public static final int MAX_PIVOT_COL_BUCKETS = 100;
    public static final int MAX_PIVOT_ROW_BUCKETS = 1000;
    public static final int MAX_EXPORT_ROWS = 10000;
    public static final int MAX_EXPORT_COLUMNS = 100;
    public static final int MAX_BATCH_EDITS = 500;
    public static final int MAX_DETAIL_ROWS = 1000;
    public static final int MAX_SELECTION_KEYS = 10000;
    public static final int MAX_FILTER_TREE_NODES = 100;
    public static final int MAX_FILTER_TREE_DEPTH = 5;
    public static final int MAX_TREE_CHILDREN = 500;
    public static final int PRESENCE_TTL_SECONDS = 45;
    public static final int PRESENCE_HEARTBEAT_SECONDS = 15;
    public static final int EXPORT_ASYNC_THRESHOLD = 10000;
    public static final int MAX_EXPORT_ASYNC_ROWS = 100000;
    public static final int SCAN_CAP = 10000;
    public static final int MAX_PRESENCE_ENTRIES = 10000;

    // ---- request/response field names ----
    public static final String GROUP_BY = "groupBy";
    public static final String AGGREGATES = "aggregates";
    public static final String GROUPS = "groups";
    public static final String SUMMARY = "summary";
    public static final String FILTER_TREE = "filterTree";
    public static final String CURSOR = "cursor";
    public static final String NEXT_CURSOR = "nextCursor";
    public static final String HAS_MORE = "hasMore";
    public static final String SELECTION = "selection";
    public static final String SELECTED_KEYS = "selectedKeys";
    public static final String EXCLUDED_KEYS = "excludedKeys";
    public static final String SELECT_ALL_FILTERED = "selectAllFiltered";
    public static final String ROW_KEY_FIELD = "rowKeyField";
    public static final String MASKED_FIELDS = "maskedFields";
    public static final String COLUMNS = "columns";
    public static final String FORMAT = "format";
    public static final String FIELD = "field";
    public static final String FUNCTION = "function";
    public static final String ALIAS = "alias";

    public static final String FORMAT_CSV = "csv";
    public static final String FORMAT_XLSX = "xlsx";

    /** Error code for optimistic-lock conflicts on batch/master-detail. */
    public static final String VERSION_CONFLICT = "GRID_VERSION_CONFLICT";
    /** Error code when an export/group/pivot exceeds a hard cap. */
    public static final String TOO_LARGE = "GRID_TOO_LARGE";
    public static final String VALIDATION = "GRID_VALIDATION";
    public static final String QUERY_TOO_BROAD = "GRID_QUERY_TOO_BROAD";

    private GridTypes() {
    }
}
