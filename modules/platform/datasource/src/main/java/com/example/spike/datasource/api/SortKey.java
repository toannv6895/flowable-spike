package com.example.spike.datasource.api;

/** One sort term; field must be declared sortable. */
public record SortKey(String field, boolean ascending) {
}
