package com.example.spike.notification.api;

import com.example.spike.kernel.error.ApiException;

/** Notification module exception carrying a stable error code and HTTP status. */
public class NotificationException extends ApiException {

    public NotificationException(String errorCode, int status, String message) {
        super(errorCode, status, message);
    }

}
