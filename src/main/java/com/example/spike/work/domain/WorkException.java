package com.example.spike.work.domain;

/** Work module exception carrying a stable error code and HTTP status. */
public class WorkException extends RuntimeException {

    private final String errorCode;
    private final int status;
    private final String problemId;

    public WorkException(String errorCode, int status, String message) {
        this(errorCode, status, null, message);
    }

    /** Single-problem error surfaced as top-level problemId, like the Form API. */
    public WorkException(String errorCode, int status, String problemId, String message) {
        super(message);
        this.errorCode = errorCode;
        this.status = status;
        this.problemId = problemId;
    }

    public String getProblemId() {
        return problemId;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public int getStatus() {
        return status;
    }
}
