package com.example.spike.datasource.api;

/**
 * Server-side masking for sensitive fields. Masked fields are
 * never filterable/sortable/groupable/measurable: filtering on a
 * masked value is an oracle for the hidden value.
 */
public enum Masking {
    NONE,
    PARTIAL,
    FULL
}
