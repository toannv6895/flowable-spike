package com.example.spike.page.domain;

import java.util.List;

/** Page module exception carrying a stable error code and HTTP status. */
public class PageException extends RuntimeException {

    private final String errorCode;
    private final int status;
    private final String problemId;
    private final transient List<ValidationProblem> problems;

    public PageException(String errorCode, int status, String message) {
        this(errorCode, status, null, message, List.of());
    }

    public PageException(String errorCode, int status, String message, List<ValidationProblem> problems) {
        this(errorCode, status, null, message, problems);
    }

    /** Single-problem error surfaced as top-level problemId. */
    public PageException(String errorCode, int status, String problemId, String message) {
        this(errorCode, status, problemId, message, List.of());
    }

    private PageException(String errorCode, int status, String problemId, String message,
                          List<ValidationProblem> problems) {
        super(message);
        this.errorCode = errorCode;
        this.status = status;
        this.problemId = problemId;
        this.problems = problems == null ? List.of() : problems;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public int getStatus() {
        return status;
    }

    public String getProblemId() {
        return problemId;
    }

    public List<ValidationProblem> getProblems() {
        return problems;
    }
}
