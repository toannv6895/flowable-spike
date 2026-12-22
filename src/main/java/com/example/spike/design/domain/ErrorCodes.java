package com.example.spike.design.domain;

/** Stable error codes returned by the design API. */
public final class ErrorCodes {
    public static final String NOT_FOUND = "DESIGN_NOT_FOUND";
    public static final String INVALID = "DESIGN_INVALID";
    public static final String CONFLICT = "DESIGN_CONFLICT";
    public static final String PACKAGE_EMPTY = "DESIGN_PACKAGE_EMPTY";
    public static final String PACKAGE_NOT_DEPLOYED = "DESIGN_PACKAGE_NOT_DEPLOYED";
    public static final String PACKAGE_NO_PREVIOUS = "DESIGN_PACKAGE_NO_PREVIOUS";
    /** Zip import/export archive failed validation (DES-04). */
    public static final String PACKAGE_ARCHIVE_INVALID =
            "DESIGN_PACKAGE_ARCHIVE_INVALID";
    public static final String PACKAGE_ARCHIVE_TOO_LARGE =
            "DESIGN_PACKAGE_ARCHIVE_TOO_LARGE";
    public static final String PACKAGE_ARCHIVE_UNSUPPORTED_VERSION =
            "DESIGN_PACKAGE_ARCHIVE_UNSUPPORTED_VERSION";
    /** Import would overwrite/move existing app or models. */
    public static final String PACKAGE_ARCHIVE_CONFLICT =
            "DESIGN_PACKAGE_ARCHIVE_CONFLICT";
    public static final String SECURITY_POLICY_UNDEFINED =
            "DESIGN_SECURITY_POLICY_UNDEFINED";
    public static final String SEQUENCE_NOT_FOUND = "DESIGN_SEQUENCE_NOT_FOUND";
    public static final String SEQUENCE_EXISTS = "DESIGN_SEQUENCE_EXISTS";
    public static final String SEQUENCE_UNDEFINED =
            "DESIGN_SEQUENCE_UNDEFINED";
    public static final String SEQUENCE_EXHAUSTED =
            "DESIGN_SEQUENCE_EXHAUSTED";
    /** Model delete blocked while another model references the key. */
    public static final String MODEL_IN_USE = "DESIGN_MODEL_IN_USE";

    private ErrorCodes() {
    }
}
