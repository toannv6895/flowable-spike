package com.example.spike.org.domain;

public final class ErrorCodes {
    public static final String INVALID = "ORG_INVALID";
    public static final String NOT_FOUND = "ORG_NOT_FOUND";
    public static final String CONFLICT = "ORG_CONFLICT";
    public static final String CYCLE = "ORG_CYCLE";
    public static final String IN_USE = "ORG_IN_USE";
    public static final String INVALID_RULE = "ORG_INVALID_RULE";
    public static final String FORBIDDEN = "ORG_FORBIDDEN";

    private ErrorCodes() {
    }
}
