package com.example.spike.page.domain;

/** Stable error codes returned by the Page API. */
public final class ErrorCodes {
    public static final String DEFINITION_NOT_FOUND = "PAGE_DEFINITION_NOT_FOUND";
    public static final String DEFINITION_INVALID = "PAGE_DEFINITION_INVALID";
    /** Invalid/conflicting list paging or search parameter (HTTP 400). */
    public static final String LIST_QUERY_INVALID = "PAGE_LIST_QUERY_INVALID";
    public static final String FORBIDDEN = "PAGE_FORBIDDEN";
    /** Save with missing/stale expectedVersion on an existing page (HTTP 409). */
    public static final String VERSION_CONFLICT = "PAGE_VERSION_CONFLICT";
    public static final String DATASOURCE_INVALID = "PAGE_DATASOURCE_INVALID";
    public static final String DATASOURCE_NOT_FOUND = "PAGE_DATASOURCE_NOT_FOUND";

    private ErrorCodes() {
    }
}
