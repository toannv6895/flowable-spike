package com.example.spike.work.api;

import com.example.spike.kernel.error.ApiException;

/** Work module exception carrying a stable error code and HTTP status. */
public class WorkException extends ApiException {

    private final String problemId;

    public WorkException(String errorCode, int status, String message) {
        this(errorCode, status, null, message);
    }

    /** Single-problem error surfaced as top-level problemId, like the Form API. */
    public WorkException(String errorCode, int status, String problemId, String message) {
        super(errorCode, status, message);
        this.problemId = problemId;
    }

    public String getProblemId() {
        return problemId;
    }

}
