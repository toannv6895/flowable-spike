package com.example.spike.assignment.domain;

/** Assignment/authority failure carrying the HTTP status and stable code. */
public class AssignmentException extends RuntimeException {
    private final String errorCode;
    private final int status;

    public AssignmentException(String errorCode, int status, String message) {
        super(message);
        this.errorCode = errorCode;
        this.status = status;
    }

    public static AssignmentException invalid(String message) {
        return new AssignmentException(ErrorCodes.INVALID, 400, message);
    }

    public static AssignmentException forbidden(String errorCode, String message) {
        return new AssignmentException(errorCode, 403, message);
    }

    public String getErrorCode() { return errorCode; }
    public int getStatus() { return status; }
}
