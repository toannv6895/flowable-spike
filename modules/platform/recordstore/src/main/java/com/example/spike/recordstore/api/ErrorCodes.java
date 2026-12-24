package com.example.spike.recordstore.api;

/** Error code ổn định của recordstore; thông điệp tiếng Việt có con số. */
public final class ErrorCodes {

    public static final String REQUIRES_POSTGRES = "RECORD_STORE_REQUIRES_POSTGRES";
    public static final String NOT_FOUND = "RECORD_NOT_FOUND";
    public static final String VERSION_CONFLICT = "RECORD_VERSION_CONFLICT";
    public static final String UNIQUE_VIOLATION = "RECORD_UNIQUE_VIOLATION";
    public static final String VALIDATION_FAILED = "RECORD_VALIDATION_FAILED";
    public static final String REFERENCE_BLOCKED = "RECORD_REFERENCE_BLOCKED";
    public static final String QUERY_FIELD_NOT_ALLOWED = "RECORD_QUERY_FIELD_NOT_ALLOWED";
    public static final String STATUS_READ_ONLY = "RECORD_STATUS_READ_ONLY";
    public static final String INVALID_TRANSITION = "RECORD_INVALID_TRANSITION";
    public static final String RECORD_TOO_LARGE = "RECORD_TOO_LARGE";

    private ErrorCodes() {
    }
}
