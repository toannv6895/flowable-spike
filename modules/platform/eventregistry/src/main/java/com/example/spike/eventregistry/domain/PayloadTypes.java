package com.example.spike.eventregistry.domain;

import java.util.Set;

/**
 * Event payload field types. Wider than the OSS engine set
 * (string/integer/long/double/boolean/json): float and dataDictionary are
 * kept in our schema and mapped to double/json when generating .event JSON.
 */
public final class PayloadTypes {
    public static final String STRING = "string";
    public static final String BOOLEAN = "boolean";
    public static final String INTEGER = "integer";
    public static final String LONG = "long";
    public static final String DOUBLE = "double";
    public static final String FLOAT = "float";
    public static final String JSON = "json";
    public static final String DATA_DICTIONARY = "dataDictionary";
    public static final Set<String> ALL =
            Set.of(STRING, BOOLEAN, INTEGER, LONG, DOUBLE, FLOAT, JSON, DATA_DICTIONARY);
    /** Correlation parameters must be hashable scalars. */
    public static final Set<String> CORRELATION =
            Set.of(STRING, BOOLEAN, INTEGER, LONG, DOUBLE, FLOAT);

    private PayloadTypes() {
    }

    /** Type written into the OSS .event definition. */
    public static String toEngineType(String type) {
        return switch (type == null ? STRING : type) {
            case FLOAT -> DOUBLE;
            case DATA_DICTIONARY -> JSON;
            default -> type;
        };
    }
}
