package com.example.spike.page.domain;

import java.util.Set;

/** Component types supported by the page schema. */
public final class PageComponentTypes {
    public static final String DATATABLE = "datatable";
    public static final String TEXT = "text";
    public static final String HEADING = "heading";
    public static final String CHART = "chart";
    public static final String KPI = "kpi";
    public static final String LIST = "list";
    public static final String DETAIL = "detail";
    public static final String FILTER_BAR = "filterBar";

    public static final Set<String> VALUES = Set.of(DATATABLE, TEXT, HEADING,
            CHART, KPI, LIST, DETAIL, FILTER_BAR);
    /** Blocks whose data comes from a datasource (detail may use scope). */
    public static final Set<String> DATA_VALUES = Set.of(DATATABLE, CHART, KPI, LIST);

    private PageComponentTypes() {
    }
}
