package com.example.spike.page.domain;

import java.util.HashSet;
import java.util.Set;

import com.example.spike.form.domain.ComponentTypes;

/**
 * Component types supported by the unified Page/Form schema: every Form
 * type except {@code userEventListenerButton} (Enterprise page palette
 * [observed-demo]), plus page-only datatable/kpi/scopeDetail and the
 * legacy block types detail/filterBar (converted on read/deploy).
 */
public final class PageComponentTypes {
    public static final String DATATABLE = "datatable";
    public static final String TEXT = "text";
    public static final String HEADING = "heading";
    public static final String CHART = "chart";
    public static final String KPI = "kpi";
    public static final String LIST = "list";
    public static final String DETAIL = "detail";
    public static final String FILTER_BAR = "filterBar";
    public static final String SCOPE_DETAIL = "scopeDetail";

    public static final Set<String> PAGE_ONLY = Set.of(DATATABLE, KPI, SCOPE_DETAIL);

    public static final Set<String> VALUES = buildValues();

    /** Components whose data comes from a page datasource. */
    public static final Set<String> DATA_VALUES = Set.of(DATATABLE, CHART, KPI, LIST);

    private static Set<String> buildValues() {
        Set<String> values = new HashSet<>(ComponentTypes.VALUES);
        values.remove(ComponentTypes.USER_EVENT_LISTENER_BUTTON);
        values.addAll(PAGE_ONLY);
        values.add(DETAIL);
        values.add(FILTER_BAR);
        return Set.copyOf(values);
    }

    private PageComponentTypes() {
    }
}
