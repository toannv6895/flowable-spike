package com.example.spike.identity.saml;

/** SAML SP failure carrying a stable error code and HTTP status. */
public class SamlException extends RuntimeException {

    private final String errorCode;
    private final int status;

    public SamlException(String errorCode, int status, String message) {
        super(message);
        this.errorCode = errorCode;
        this.status = status;
    }

    public SamlException(String errorCode, int status, String message,
                         Throwable cause) {
        super(message, cause);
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
