package com.example.spike.serviceregistry.api;

/** Stable error codes returned by the Service Registry API and engine tasks. */
public final class ErrorCodes {
    public static final String DEFINITION_INVALID = "DEFINITION_INVALID";
    public static final String DEFINITION_CORRUPT = "DEFINITION_CORRUPT";
    public static final String DEPLOY_FAILED = "DEPLOY_FAILED";
    public static final String SERVICE_NOT_FOUND = "SERVICE_NOT_FOUND";
    public static final String OPERATION_NOT_FOUND = "OPERATION_NOT_FOUND";
    public static final String SERVICE_FORBIDDEN = "SERVICE_FORBIDDEN";
    public static final String SERVICE_NOT_CONFIGURED = "SERVICE_NOT_CONFIGURED";
    public static final String SERVICE_TYPE_UNSUPPORTED = "SERVICE_TYPE_UNSUPPORTED";
    public static final String SERVICE_CALL_FAILED = "SERVICE_CALL_FAILED";
    public static final String SERVICE_BAD_RESPONSE = "SERVICE_BAD_RESPONSE";
    public static final String SERVICE_HOST_NOT_ALLOWED = "SERVICE_HOST_NOT_ALLOWED";
    public static final String SERVICE_HTTP_PREFIX = "SERVICE_HTTP_";
    public static final String INPUT_REQUIRED = "INPUT_REQUIRED";
    public static final String INPUT_TYPE_INVALID = "INPUT_TYPE_INVALID";
    public static final String INPUT_EXPRESSION_INVALID = "INPUT_EXPRESSION_INVALID";
    public static final String OUTPUT_MISSING = "OUTPUT_MISSING";
    public static final String OUTPUT_SCHEMA_INVALID = "OUTPUT_SCHEMA_INVALID";
    public static final String MAPPING_INVALID = "MAPPING_INVALID";
    public static final String AUTH_TYPE_UNSUPPORTED = "AUTH_TYPE_UNSUPPORTED";
    public static final String OAUTH2_TOKEN_FAILED = "OAUTH2_TOKEN_FAILED";
    public static final String SECRET_NOT_FOUND = "SECRET_NOT_FOUND";
    public static final String JDBC_PROFILE_NOT_FOUND = "JDBC_PROFILE_NOT_FOUND";
    public static final String JDBC_PROFILE_INVALID = "JDBC_PROFILE_INVALID";
    public static final String JDBC_WRITE_FORBIDDEN = "JDBC_WRITE_FORBIDDEN";
    public static final String JDBC_ROW_CAP_EXCEEDED = "JDBC_ROW_CAP_EXCEEDED";
    public static final String SQL_NOT_ALLOWED = "SQL_NOT_ALLOWED";
    public static final String BEAN_TYPE_INVALID = "BEAN_TYPE_INVALID";
    public static final String OPENAPI_INVALID = "OPENAPI_INVALID";

    private ErrorCodes() {
    }
}
