package com.example.spike.sla.domain;

import java.util.List;

/** SLA module exception carrying a stable error code and HTTP status. */
public class SlaException extends RuntimeException {

    private final String errorCode;
    private final int status;
    private final transient List<ValidationProblem> problems;

    public SlaException(String errorCode, int status, String message) {
        this(errorCode, status, message, List.of());
    }

    public SlaException(String errorCode, int status, String message, List<ValidationProblem> problems) {
        super(message);
        this.errorCode = errorCode;
        this.status = status;
        this.problems = problems == null ? List.of() : problems;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public int getStatus() {
        return status;
    }

    public List<ValidationProblem> getProblems() {
        return problems;
    }
}
