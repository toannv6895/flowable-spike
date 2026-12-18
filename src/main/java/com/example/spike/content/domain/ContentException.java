package com.example.spike.content.domain;

/** Content module exception carrying a stable error code and HTTP status. */
public class ContentException extends RuntimeException {

    private final String errorCode;
    private final int status;
    private final String problemId;

    public ContentException(String errorCode, int status, String problemId, String message) {
        super(message);
        this.errorCode = errorCode;
        this.status = status;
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

    public String getErrorCode() {
        return errorCode;
    }

    public int getStatus() {
        return status;
    }

    public String getProblemId() {
        return problemId;
    }
}
