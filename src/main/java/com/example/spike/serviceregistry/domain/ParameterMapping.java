package com.example.spike.serviceregistry.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Input mapping: service parameter {@code name} is filled from process/case
 * variable {@code variable} (or a literal {@code value}).
 * Output mapping: JSON {@code path} in the response is written to variable
 * {@code variable}, honouring the missing/null/apply-on policies observed in
 * the Flowable Enterprise demo model (missingValueConfig / nullValueConfig /
 * applyMappingConfig).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ParameterMapping(String name, String variable, String value, String path,
                               String missing, String nullValue, String applyOn, String expression) {

    public ParameterMapping(String name, String variable, String value, String path,
                            String missing, String nullValue, String applyOn) {
        this(name, variable, value, path, missing, nullValue, applyOn, null);
    }

    public boolean ignoreWhenMissing() {
        return !MappingPolicies.MISSING_FAIL.equalsIgnoreCase(missing);
    }

    public boolean setNullWhenNull() {
        return !MappingPolicies.NULL_IGNORE.equalsIgnoreCase(nullValue);
    }

    /** onSuccess (default) | onError | always */
    public boolean appliesOn(boolean success) {
        if (applyOn == null || applyOn.isBlank() || MappingPolicies.APPLY_ON_SUCCESS.equalsIgnoreCase(applyOn)) {
            return success;
        }
        if (MappingPolicies.APPLY_ALWAYS.equalsIgnoreCase(applyOn)) {
            return true;
        }
        if (MappingPolicies.APPLY_ON_ERROR.equalsIgnoreCase(applyOn)) {
            return !success;
        }
        return success;
    }
}
