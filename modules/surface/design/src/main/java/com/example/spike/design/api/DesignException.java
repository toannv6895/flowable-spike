package com.example.spike.design.api;

import com.example.spike.kernel.error.ApiException;

/** Design module exception carrying a stable error code and HTTP status. */
public class DesignException extends ApiException {

    public DesignException(String errorCode, int status, String message) {
        super(errorCode, status, message);
    }

}
