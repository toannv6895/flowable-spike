package com.example.spike.form.domain;

import java.util.Set;

/**
 * Query-table contract shared by the definition validator and the runtime
 * endpoint ({@code POST /api/forms/query-table}): a component carries
 * {@code query:{source, definitionKey?, filters:[{field, operator, value}]}}
 * and the endpoint accepts the same shape plus {@code page/perPage/sorts}.
 * Only whitelisted sources/operators and regex-checked field names are ever
 * honoured; no free-form SQL/expression reaches a query.
 */
public final class QueryTypes {
    /** Rows are data object instances of {@code definitionKey} (tenant-scoped). */
    public static final String SOURCE_DATA_OBJECT = "dataObject";
    /** Rows are running process instances; filters run on their variables. */
    public static final String SOURCE_PROCESS_VARIABLES = "processVariables";
    /** Rows are Record instances of {@code definitionKey} (tenant-scoped). */
    public static final String SOURCE_RECORD = "record";

    public static final Set<String> SOURCES = Set.of(SOURCE_DATA_OBJECT, SOURCE_PROCESS_VARIABLES, SOURCE_RECORD);

    public static final String OP_EQ = "eq";
    public static final String OP_NE = "ne";
    public static final String OP_GT = "gt";
    public static final String OP_GTE = "gte";
    public static final String OP_LT = "lt";
    public static final String OP_LTE = "lte";
    public static final String OP_CONTAINS = "contains";
    public static final String OP_NOT_CONTAINS = "notContains";
    public static final String OP_STARTS_WITH = "startsWith";
    public static final String OP_ENDS_WITH = "endsWith";
    public static final String OP_IN = "in";
    public static final String OP_NOT_IN = "notIn";
    public static final String OP_BETWEEN = "between";
    public static final String OP_EMPTY = "empty";
    public static final String OP_NOT_EMPTY = "notEmpty";

    public static final Set<String> OPERATORS = Set.of(OP_EQ, OP_NE, OP_GT, OP_GTE,
            OP_LT, OP_LTE, OP_CONTAINS, OP_NOT_CONTAINS, OP_STARTS_WITH,
            OP_ENDS_WITH, OP_IN, OP_NOT_IN, OP_BETWEEN, OP_EMPTY, OP_NOT_EMPTY);

    /** Operators that take no comparison value. */
    public static final Set<String> VALUELESS_OPERATORS = Set.of(OP_EMPTY, OP_NOT_EMPTY);

    /** Operators whose value is an array of scalars (in/notIn/between). */
    public static final Set<String> ARRAY_VALUE_OPERATORS =
            Set.of(OP_IN, OP_NOT_IN, OP_BETWEEN);

    /** Filter-builder tree node kinds: {op:"and"|"or", children:[...]},
     *  {op:"not", child:{...}} or a leaf {field, operator, value}. */
    public static final String TREE_AND = "and";
    public static final String TREE_OR = "or";
    public static final String TREE_NOT = "not";

    /**
     * Field/column name: an identifier, optionally dotted for nested fields
     * ({@code customer.name}). Anything else (spaces, brackets, operators,
     * leading digit/dot) is rejected before it can reach a lookup.
     */
    public static final String FIELD_NAME_REGEX =
            "[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)*";

    /** Sort directions accepted in {@code sorts} entries. */
    public static final String DIR_ASC = "asc";
    public static final String DIR_DESC = "desc";

    private QueryTypes() {
    }
}
