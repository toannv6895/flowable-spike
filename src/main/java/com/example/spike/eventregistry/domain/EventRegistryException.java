package com.example.spike.eventregistry.domain;

import java.util.List;

/** Channel/Event module exception carrying a stable error code and HTTP status. */
public class EventRegistryException extends RuntimeException {

    private final String errorCode;
    private final int status;
    private final transient List<ValidationProblem> problems;

    public EventRegistryException(String errorCode, int status, String message) {
        this(errorCode, status, message, List.of());
    }

    public EventRegistryException(String errorCode, int status, String message,
                                  List<ValidationProblem> problems) {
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
