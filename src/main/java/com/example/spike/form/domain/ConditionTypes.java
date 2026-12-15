package com.example.spike.form.domain;

import java.util.Set;

/**
 * Condition tree node types and comparison operators. A condition node is an
 * object with a {@code type}: {@code and}/{@code or} carry a non-empty
 * {@code children} array, {@code not} carries one {@code child},
 * {@code comparison} carries {@code variable}, {@code operator} and
 * {@code value}, and {@code empty}/{@code notEmpty} carry {@code variable}.
 */
public final class ConditionTypes {
    public static final String AND = "and";
    public static final String OR = "or";
    public static final String NOT = "not";
    public static final String COMPARISON = "comparison";
    public static final String EMPTY = "empty";
    public static final String NOT_EMPTY = "notEmpty";

    public static final Set<String> VALUES = Set.of(AND, OR, NOT, COMPARISON, EMPTY, NOT_EMPTY);

    public static final String OP_EQ = "eq";
    public static final String OP_NE = "ne";
    public static final String OP_GT = "gt";
    public static final String OP_GTE = "gte";
    public static final String OP_LT = "lt";
    public static final String OP_LTE = "lte";
    public static final String OP_CONTAINS = "contains";
    public static final String OP_IN = "in";

    public static final Set<String> OPERATORS = Set.of(OP_EQ, OP_NE, OP_GT, OP_GTE, OP_LT, OP_LTE,
            OP_CONTAINS, OP_IN);

    private ConditionTypes() {
    }
}
