package com.example.spike.kernel.error;

/**
 * Shared supertype of the module API exceptions (step 6a): a stable
 * error code plus HTTP status. No exception handler catches this
 * type; each module handler keeps catching its own subclass, so
 * error mapping is unchanged.
 */
public class ApiException extends RuntimeException {

    private final String errorCode;
    private final int status;

    public ApiException(String errorCode, int status, String message) {
        super(message);
        this.errorCode = errorCode;
        this.status = status;
    }

    public ApiException(String errorCode, int status, String message,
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
