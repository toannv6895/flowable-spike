package com.example.spike.modeling.domain;

/** Stable error codes returned by the Modeling API. */
public final class ErrorCodes {
    public static final String DEFINITION_NOT_FOUND = "MODELING_DEFINITION_NOT_FOUND";
    public static final String DEFINITION_INVALID = "MODELING_DEFINITION_INVALID";
    public static final String TYPE_UNSUPPORTED = "MODELING_TYPE_UNSUPPORTED";
    public static final String XML_MISSING = "MODELING_XML_MISSING";
    public static final String DEPLOY_FAILED = "MODELING_DEPLOY_FAILED";
    public static final String START_FAILED = "MODELING_START_FAILED";
    public static final String EVALUATE_FAILED = "MODELING_EVALUATE_FAILED";
    public static final String LOCKED = "MODELING_LOCKED";
    public static final String VERSION_CONFLICT = "MODELING_VERSION_CONFLICT";

    private ErrorCodes() {
    }
}
