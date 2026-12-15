package com.example.spike.page.domain;

import java.util.Set;

/** Component types supported by the page schema. */
public final class PageComponentTypes {
    public static final String DATATABLE = "datatable";
    public static final String TEXT = "text";
    public static final String HEADING = "heading";

    public static final Set<String> VALUES = Set.of(DATATABLE, TEXT, HEADING);

    private PageComponentTypes() {
    }
}
