package com.example.spike.report.domain;

/**
 * One named home for every report-definition cap the semantic
 * validator enforces (Robert-1d, ledger mục 9/10 root cause: caps
 * were literals scattered through the validator, the JSON Schema
 * and the designer panel, so the three drifted apart).
 *
 * <p>The JSON Schema in {@code contracts/report} mirrors the
 * length/count caps below; {@code ReportSchemaContractS13Test}
 * pins schema maxLength/maxItems to these constants and the two
 * schema copies byte-equal, so a one-sided cap change turns the
 * contract test red. The designer panel is expected to mirror the
 * same numbers (FE lane); nothing here is generated yet.
 */
public final class ReportLimits {

    private ReportLimits() {
    }

    // ---- structural caps ----
    public static final int MAX_GROUPS = 3;
    public static final int MAX_EXPRESSION_DEPTH = 32;
    public static final int MAX_EXPRESSION_NODES = 500;
    public static final int MAX_ROWS_LIMIT = 100_000;
    /** Total elements across bands/containers (schema: 500/band). */
    public static final int MAX_ELEMENTS = 1_000;
    /** Geometry ceiling: page sizes are A3..LEGAL, so anything
     * near metres is a layout/compile bomb, not a report. */
    public static final double MAX_GEOMETRY_MM = 2_000;
    public static final int MAX_SUBREPORTS = 10;
    public static final int MAX_CONTAINER_CHILDREN = 20;
    public static final int MAX_TABLE_COLUMNS = 50;
    public static final int MAX_COLUMN_GROUPS = 20;
    public static final int MAX_COLUMN_GROUP_CHILDREN = 50;
    public static final int MAX_TOC_ENTRIES = 100;
    public static final int MAX_DATASET_FILTERS = 20;
    public static final int MAX_SECONDARY_DATASETS = 5;
    public static final int MAX_DATASET_FIELDS = 200;
    public static final int MAX_PARAMETER_OPTIONS = 200;
    public static final int MAX_SUBREPORT_PARAMETERS = 20;
    public static final int MAX_STYLES = 100;
    public static final int MAX_PERMISSION_GROUPS = 100;

    // ---- text length caps (chars, schema maxLength mirrors) ----
    /** Generic label cap: column/group/footer/crosstab/TOC/
     * bookmark/hyperlink display text. */
    public static final int MAX_LABEL_CHARS = 200;
    public static final int MAX_TEXT_CHARS = 5_000;
    public static final int MAX_CHART_TITLE_CHARS = 200;
    public static final int MAX_CHART_AXIS_TITLE_CHARS = 100;
    public static final int MAX_GAUGE_LABEL_CHARS = 200;
    public static final int MAX_CHECKBOX_LABEL_CHARS = 200;
    public static final int MAX_ALT_TEXT_CHARS = 300;
    public static final int MAX_WATERMARK_CHARS = 100;
    public static final int MAX_ROW_NUMBER_LABEL_CHARS = 50;
    public static final int MAX_PERMISSION_GROUP_NAME_CHARS = 255;
}
