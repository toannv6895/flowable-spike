package com.example.spike.datadictionary.api;

import com.example.spike.kernel.error.ApiException;

public class DataDictionaryException extends ApiException {

    public DataDictionaryException(String errorCode, int status, String message) {
        super(errorCode, status, message);
    }

}
