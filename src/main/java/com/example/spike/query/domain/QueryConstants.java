package com.example.spike.query.domain;

import java.util.Set;

/**
 * Query model vocabulary [observed-demo 2026-12-18]: a template
 * query over the case/work search index —
 * {@code {key,name,type:"template-query",subType:"safe-query",
 * sourceIndex,parameters,sortParameters,templateFilter}}. Locally
 * there is no search index yet (RPT-01), so execution evaluates the
 * rendered bool query over live Work data in memory; schema and API
 * stay the observed ones so the executor can be swapped later.
 */
public final class QueryConstants {

    public static final String DEFAULT_TENANT = "default";
    public static final String MODEL_KEY_PATTERN =
            "[A-Za-z][A-Za-z0-9_-]*";

    public static final String TYPE_TEMPLATE_QUERY = "template-query";
    public static final String SUBTYPE_SAFE_QUERY = "safe-query";
    public static final String SOURCE_CASE_INSTANCES = "case-instances";
    public static final String SOURCE_WORK_INSTANCES = "work-instances";
    public static final Set<String> SOURCE_INDEXES =
            Set.of(SOURCE_CASE_INSTANCES, SOURCE_WORK_INSTANCES);

    public static final Set<String> PARAMETER_TYPES = Set.of(
            "string", "long", "integer", "double", "boolean", "date");

    /** Row scan cap for the in-memory executor (no index yet). */
    public static final int MAX_SCAN_ROWS = 5000;
    public static final int DEFAULT_PAGE_SIZE = 50;
    public static final int MAX_PAGE_SIZE = 200;

    // Clean-room seed (own template, observed shape).
    public static final String SEED_KEY = "loanCaseQuery";
    public static final String SEED_NAME = "Loan Case Query";

    // Error codes.
    public static final String ERR_NOT_FOUND = "QUERY_NOT_FOUND";
    public static final String ERR_INVALID = "QUERY_INVALID";
    public static final String ERR_CONFLICT = "QUERY_CONFLICT";
    public static final String ERR_TEMPLATE_UNSUPPORTED =
            "QUERY_TEMPLATE_UNSUPPORTED";
    public static final String ERR_CLAUSE_UNSUPPORTED =
            "QUERY_CLAUSE_UNSUPPORTED";
    public static final String ERR_PARAMETER = "QUERY_PARAMETER_INVALID";

    private QueryConstants() {
    }
}
