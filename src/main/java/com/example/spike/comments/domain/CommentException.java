package com.example.spike.comments.domain;

/**
 * Comments module exception carrying a stable error code and HTTP status.
 * Messages are sanitized: no raw ids of other tenants, no stack detail.
 */
public class CommentException extends RuntimeException {

    private final String errorCode;
    private final int status;

    public CommentException(String errorCode, int status, String message) {
        super(message);
        this.errorCode = errorCode;
        this.status = status;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public int getStatus() {
        return status;
    }

    public static CommentException validation(String message) {
        return new CommentException(ErrorCodes.VALIDATION_FAILED, 400, message);
    }

    public static CommentException notFound() {
        return new CommentException(ErrorCodes.NOT_FOUND, 404,
                "Comment not found");
    }

    public static CommentException scopeNotFound() {
        return new CommentException(ErrorCodes.SCOPE_NOT_FOUND, 404,
                "Comment scope not found");
    }

    public static CommentException forbidden(String message) {
        return new CommentException(ErrorCodes.FORBIDDEN, 403, message);
    }

    public static CommentException versionConflict() {
        return new CommentException(ErrorCodes.VERSION_CONFLICT, 409,
                "Comment was changed by someone else; reload and retry");
    }
}
