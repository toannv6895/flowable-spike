package com.example.spike.datadictionary.domain;

public final class ErrorCodes {
    public static final String FORBIDDEN = "DICTIONARY_FORBIDDEN";
    public static final String DEFINITION_INVALID = "DICTIONARY_DEFINITION_INVALID";
    public static final String DEFINITION_NOT_FOUND = "DICTIONARY_NOT_FOUND";
    public static final String TYPE_NOT_FOUND = "DICTIONARY_TYPE_NOT_FOUND";
    public static final String VALUE_INVALID = "DICTIONARY_VALUE_INVALID";
    public static final String DEFINITION_CORRUPT = "DICTIONARY_DEFINITION_CORRUPT";

    private ErrorCodes() {
    }
}
