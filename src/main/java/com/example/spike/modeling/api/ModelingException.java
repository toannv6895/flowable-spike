package com.example.spike.modeling.api;

import com.example.spike.kernel.error.ApiException;

/** Modeling module exception carrying a stable error code and HTTP status. */
public class ModelingException extends ApiException {

    public ModelingException(String errorCode, int status, String message) {
        super(errorCode, status, message);
    }

}
