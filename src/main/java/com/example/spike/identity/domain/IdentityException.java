package com.example.spike.identity.domain;

/** Identity module exception carrying a stable error code and HTTP status. */
public class IdentityException extends RuntimeException {

    private final String errorCode;
    private final int status;
    private final String stepUpUrl;

    public IdentityException(String errorCode, int status, String message) {
        this(errorCode, status, message, null);
    }

    /**
     * Step-up rejection: {@code stepUpUrl} is the structured redirect
     * target the frontend sends the user to for MFA re-authentication;
     * it travels as its own response field, never embedded in the
     * human message.
     */
    public IdentityException(String errorCode, int status, String message,
            String stepUpUrl) {
        super(message);
        this.errorCode = errorCode;
        this.status = status;
        this.stepUpUrl = stepUpUrl;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public int getStatus() {
        return status;
    }

    public String getStepUpUrl() {
        return stepUpUrl;
    }
}
