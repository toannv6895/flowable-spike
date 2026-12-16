package com.example.spike.modeling.domain;

/** Modeling module exception carrying a stable error code and HTTP status. */
public class ModelingException extends RuntimeException {

    private final String errorCode;
    private final int status;

    public ModelingException(String errorCode, int status, String message) {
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
