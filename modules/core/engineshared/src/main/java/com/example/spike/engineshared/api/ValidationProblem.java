package com.example.spike.engineshared.api;

import java.util.List;

/**
 * One validation problem: stable id, severity ({@code error}|
 * {@code warning}), message (step 7c2, contract freeze). Temporary
 * home is {@code engineshared.api} since the step 7d physical split. Same components and
 * {@code isError} JSON shape as the former
 * {@code modeling.domain.ValidationProblem}.
 */
public record ValidationProblem(String id, String severity,
                                String message) {

    public static final String ERROR = "error";
    public static final String WARNING = "warning";

    /**
     * Validation outcome shared by the three validation contracts
     * and the design dispatch (nested here per the contract freeze
     * to stay inside the api-surface class ceiling). {@code valid}
     * is exactly "no error-severity problem", problem order is
     * behaviour and is preserved verbatim.
     */
    public record ValidationResult(boolean valid,
                                   List<ValidationProblem> problems) {
    }

    public static ValidationProblem error(String id, String message) {
        return new ValidationProblem(id, ERROR, message);
    }

    public static ValidationProblem warning(String id, String message) {
        return new ValidationProblem(id, WARNING, message);
    }

    public boolean isError() {
        return ERROR.equals(severity);
    }
}
