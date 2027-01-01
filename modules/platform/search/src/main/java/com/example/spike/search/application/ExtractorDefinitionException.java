package com.example.spike.search.application;

import com.example.spike.search.api.SearchException;

/**
 * Variable-extractor definition validation failure (HTTP 422).
 * Distinct from {@link SearchException#invalid} (400, malformed
 * request): the body parsed but the definition breaks a contract
 * rule in docs/variable-extractor/PLAN-20261227.md (B0).
 */
public class ExtractorDefinitionException extends SearchException {

    public static final String ERR_INVALID =
            "VARIABLE_EXTRACTOR_INVALID";
    public static final String ERR_PREVIEW_UNAVAILABLE =
            "VARIABLE_EXTRACTOR_PREVIEW_UNAVAILABLE";

    public ExtractorDefinitionException(String message) {
        super(ERR_INVALID, 422, message);
    }

    public ExtractorDefinitionException(String errorCode, int status,
                                        String message) {
        super(errorCode, status, message);
    }
}
