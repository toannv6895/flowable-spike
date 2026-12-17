package com.example.spike.notification.domain;

/** Notification module exception carrying a stable error code and HTTP status. */
public class NotificationException extends RuntimeException {

    private final String errorCode;
    private final int status;

    public NotificationException(String errorCode, int status, String message) {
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
