package com.example.spike.dashboard.component.domain;

import java.util.Set;

/**
 * Dashboard component model vocabulary [observed-demo 2026-12-18]:
 * {@code {key,name,description,type:value|pieChart|barChart|lineChart|
 * table,subType,category:agent|case|process|task|null,inputParameters:
 * [{name,label,type,required}],queryModel:{key},configuration,options,
 * queryResultMapping:{aggregationDefinitions:[{name}]},previewData}}.
 * Local extension [own]: {@code configuration.source}
 * (cases|processes|tasks|slaDefinitions) + labelField/valueField/
 * aggregate/columns so a component without a query model still renders
 * from the Work data sources; observed demo returns 404 on data query
 * when there is no queryModel and no local source either.
 */
public final class DashboardComponentConstants {

    public static final String MODEL_KEY_PATTERN =
            "[A-Za-z][A-Za-z0-9_-]*";
    public static final Set<String> TYPES = Set.of(
            "value", "pieChart", "barChart", "lineChart", "table");
    public static final Set<String> CATEGORIES = Set.of(
            "agent", "case", "process", "task");
    public static final Set<String> SOURCES = Set.of(
            "cases", "processes", "tasks", "slaDefinitions");
    public static final Set<String> PARAMETER_TYPES = Set.of(
            "string", "long", "integer", "double", "boolean", "date");

    public static final String SEED_KEY = "loanCasesByStatus";
    public static final String SEED_NAME = "Loan Cases by Status";

    public static final String ERR_NOT_FOUND =
            "DASHBOARD_COMPONENT_NOT_FOUND";
    public static final String ERR_INVALID =
            "DASHBOARD_COMPONENT_INVALID";
    public static final String ERR_CONFLICT =
            "DASHBOARD_COMPONENT_CONFLICT";
    public static final String ERR_NO_QUERY =
            "DASHBOARD_COMPONENT_NO_QUERY";
    public static final String ERR_PARAMETER =
            "DASHBOARD_COMPONENT_PARAMETER_INVALID";

    private DashboardComponentConstants() {
    }
}
