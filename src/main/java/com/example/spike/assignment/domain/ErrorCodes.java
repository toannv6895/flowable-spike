package com.example.spike.assignment.domain;

/** Stable error codes returned by the assignment / authority API. */
public final class ErrorCodes {
    public static final String INVALID = "ASSIGNMENT_INVALID";
    public static final String FORBIDDEN = "ASSIGNMENT_FORBIDDEN";
    public static final String AUTHORITY_LIMIT_EXCEEDED = "AUTHORITY_LIMIT_EXCEEDED";
    public static final String AUTHORITY_NO_AUTHORITY = "AUTHORITY_NO_AUTHORITY";
    public static final String AUTHORITY_SEGREGATION_OF_DUTIES =
            "AUTHORITY_SEGREGATION_OF_DUTIES";
    public static final String AUTHORITY_AMOUNT_MISSING = "AUTHORITY_AMOUNT_MISSING";
    public static final String AUTHORITY_INITIATOR_MISSING =
            "AUTHORITY_INITIATOR_MISSING";
    public static final String AUTHORITY_COMPLETER_REQUIRED =
            "AUTHORITY_COMPLETER_REQUIRED";

    private ErrorCodes() {
    }
}
