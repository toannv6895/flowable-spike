package com.example.spike.identity.domain;

/** Identity module exception carrying a stable error code and HTTP status. */
public class IdentityException extends RuntimeException {

    private final String errorCode;
    private final int status;

    public IdentityException(String errorCode, int status, String message) {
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
}
