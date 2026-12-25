package com.example.spike.datasource.api;

/** Stable error codes; UI maps them to neutral messages. */
public final class ErrorCodes {
    public static final String ACTOR_REQUIRED = "DATASOURCE_ACTOR_REQUIRED";
    public static final String SOURCE_NOT_FOUND = "DATASOURCE_NOT_FOUND";
    public static final String SOURCE_FORBIDDEN = "DATASOURCE_FORBIDDEN";
    public static final String FIELD_NOT_ALLOWED = "DATASOURCE_FIELD_NOT_ALLOWED";
    public static final String OPERATOR_NOT_ALLOWED = "DATASOURCE_OPERATOR_NOT_ALLOWED";
    public static final String CAPABILITY_NOT_SUPPORTED = "DATASOURCE_CAPABILITY_NOT_SUPPORTED";
    public static final String SCAN_CAP_EXCEEDED = "DATASOURCE_SCAN_CAP_EXCEEDED";
    public static final String INVALID_QUERY = "DATASOURCE_INVALID_QUERY";

    private ErrorCodes() {
    }
}
