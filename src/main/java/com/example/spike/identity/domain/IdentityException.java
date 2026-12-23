package com.example.spike.identity.domain;

import com.example.spike.kernel.error.ApiException;

/** Identity module exception carrying a stable error code and HTTP status. */
public class IdentityException extends ApiException {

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
        super(errorCode, status, message);
        this.stepUpUrl = stepUpUrl;
    }

    public String getStepUpUrl() {
        return stepUpUrl;
    }
}
