package com.example.spike.form.api;

import com.example.spike.kernel.error.ApiException;

import java.util.List;

/** Form module exception carrying a stable error code and HTTP status. */
public class FormException extends ApiException {

    private final String problemId;
    private final transient List<ValidationProblem> problems;
    /** Q2 structured grid details: errors[]/warnings[]/conflicts[]. */
    private final transient java.util.Map<String, Object> details;

    public FormException(String errorCode, int status, String message) {
        this(errorCode, status, message, List.of());
    }

    public FormException(String errorCode, int status, String message, List<ValidationProblem> problems) {
        this(errorCode, status, null, message, problems);
    }

    /** Single-problem error (e.g. taskHasNoForm) surfaced as top-level problemId. */
    public FormException(String errorCode, int status, String problemId, String message) {
        this(errorCode, status, problemId, message, List.of());
    }

    public FormException(String errorCode, int status, String problemId,
                         String message,
                         java.util.Map<String, Object> details) {
        this(errorCode, status, problemId, message, List.of(), details);
    }

    private FormException(String errorCode, int status, String problemId, String message,
                          List<ValidationProblem> problems) {
        this(errorCode, status, problemId, message, problems,
                java.util.Map.of());
    }

    private FormException(String errorCode, int status, String problemId, String message,
                          List<ValidationProblem> problems,
                          java.util.Map<String, Object> details) {
        super(errorCode, status, message);
        this.problemId = problemId;
        this.details = details == null ? java.util.Map.of() : details;
        // Gate B: problems[] never carries exact duplicates (same
        // record from two validator branches); problems differing
        // in any field stay, first-seen order is preserved.
        this.problems = problems == null ? List.of()
                : List.copyOf(new java.util.LinkedHashSet<>(problems));
    }

    public String getProblemId() {
        return problemId;
    }

    public List<ValidationProblem> getProblems() {
        return problems;
    }

    public java.util.Map<String, Object> getDetails() {
        return details;
    }
}
