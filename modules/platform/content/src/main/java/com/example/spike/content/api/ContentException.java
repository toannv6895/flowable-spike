package com.example.spike.content.api;

import com.example.spike.kernel.error.ApiException;

/** Content module exception carrying a stable error code and HTTP status. */
public class ContentException extends ApiException {

    private final String problemId;

    public ContentException(String errorCode, int status, String problemId, String message) {
        super(errorCode, status, message);
        this.problemId = problemId;
    }

    public static ContentException notFound(String message) {
        return new ContentException(ContentConstants.ERR_NOT_FOUND, 404,
                ContentConstants.PROBLEM_NOT_FOUND, message);
    }

    public static ContentException forbidden(String message) {
        return new ContentException(ContentConstants.ERR_FORBIDDEN, 403,
                ContentConstants.PROBLEM_FORBIDDEN, message);
    }

    public static ContentException conflict(String problemId, String message) {
        return new ContentException(ContentConstants.ERR_CONFLICT, 409,
                problemId, message);
    }

    public static ContentException invalid(String problemId, String message) {
        return new ContentException(ContentConstants.ERR_INVALID, 400, problemId, message);
    }

    public String getProblemId() {
        return problemId;
    }
}
