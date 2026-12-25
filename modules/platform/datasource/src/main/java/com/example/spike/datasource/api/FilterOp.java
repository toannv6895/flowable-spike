package com.example.spike.datasource.api;

/** Comparison operators; allowed set depends on field type. */
public enum FilterOp {
    EQ, NE, LT, LTE, GT, GTE, IN, NOT_IN, RANGE,
    CONTAINS, STARTS_WITH, ENDS_WITH
}
