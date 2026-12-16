package com.example.spike.design.domain;

/** Design module exception carrying a stable error code and HTTP status. */
public class DesignException extends RuntimeException {
    private final String errorCode;
    private final int status;

    public DesignException(String errorCode, int status, String message) {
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
