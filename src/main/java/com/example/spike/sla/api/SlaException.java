package com.example.spike.sla.api;

import com.example.spike.kernel.error.ApiException;

import java.util.List;

/** SLA module exception carrying a stable error code and HTTP status. */
public class SlaException extends ApiException {

    private final transient List<ValidationProblem> problems;

    public SlaException(String errorCode, int status, String message) {
        this(errorCode, status, message, List.of());
    }

    public SlaException(String errorCode, int status, String message, List<ValidationProblem> problems) {
        super(errorCode, status, message);
        this.problems = problems == null ? List.of() : problems;
    }

    public List<ValidationProblem> getProblems() {
        return problems;
    }
}
