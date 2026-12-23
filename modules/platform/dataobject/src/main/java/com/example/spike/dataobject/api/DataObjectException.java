package com.example.spike.dataobject.api;

import com.example.spike.kernel.error.ApiException;

public class DataObjectException extends ApiException {

    public DataObjectException(String errorCode, int status, String message) {
        super(errorCode, status, message);
    }

}
