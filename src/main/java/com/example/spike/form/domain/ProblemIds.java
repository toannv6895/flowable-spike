package com.example.spike.form.domain;

/** Validation problem ids returned by the form definition validator. */
public final class ProblemIds {
    public static final String INVALID_DEFINITION = "invalidDefinition";
    public static final String MISSING_KEY = "missingKey";
    public static final String MISSING_NAME = "missingName";
    public static final String KEY_MISMATCH = "keyMismatch";
    public static final String INVALID_COMPONENTS = "invalidComponents";
    public static final String INVALID_COMPONENT = "invalidComponent";
    public static final String MISSING_COMPONENT_ID = "missingComponentId";
    public static final String DUPLICATE_COMPONENT_ID = "duplicateComponentId";
    public static final String MISSING_COMPONENT_TYPE = "missingComponentType";
    public static final String INVALID_COMPONENT_TYPE = "invalidComponentType";
    public static final String MISSING_COMPONENT_VARIABLE = "missingComponentVariable";
    public static final String DUPLICATE_VARIABLE = "duplicateVariable";
    public static final String INVALID_OUTCOMES = "invalidOutcomes";
    public static final String INVALID_OUTCOME = "invalidOutcome";
    public static final String MISSING_OUTCOME_VALUE = "missingOutcomeValue";
    public static final String DUPLICATE_OUTCOME_VALUE = "duplicateOutcomeValue";
    public static final String MULTIPLE_PRIMARY_OUTCOMES = "multiplePrimaryOutcomes";
    public static final String INVALID_CONDITION = "invalidCondition";

    private ProblemIds() {
    }
}
