package com.example.spike.org.domain;

/** Org directory failure carrying the HTTP status and stable error code. */
public class OrgException extends RuntimeException {
    private final String errorCode;
    private final int status;

    public OrgException(String errorCode, int status, String message) {
        super(message);
        this.errorCode = errorCode;
        this.status = status;
    }

    public static OrgException invalid(String message) {
        return new OrgException(ErrorCodes.INVALID, 400, message);
    }

    public static OrgException notFound(String message) {
        return new OrgException(ErrorCodes.NOT_FOUND, 404, message);
    }

    public static OrgException conflict(String message) {
        return new OrgException(ErrorCodes.CONFLICT, 409, message);
    }

    public static OrgException cycle(String message) {
        return new OrgException(ErrorCodes.CYCLE, 422, message);
    }

    public static OrgException inUse(String message) {
        return new OrgException(ErrorCodes.IN_USE, 409, message);
    }

    public String getErrorCode() { return errorCode; }
    public int getStatus() { return status; }
}
