package com.example.spike.engineshared.api;

import com.example.spike.kernel.error.ApiException;

/** Modeling module exception carrying a stable error code and HTTP status. */
public class EngineException extends ApiException {

    public EngineException(String errorCode, int status, String message) {
        super(errorCode, status, message);
    }

}
