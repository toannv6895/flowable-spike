package com.example.spike.datadictionary.domain;

public class DataDictionaryException extends RuntimeException {
    private final String errorCode;
    private final int status;

    public DataDictionaryException(String errorCode, int status, String message) {
        super(message);
        this.errorCode = errorCode;
        this.status = status;
    }

    public String getErrorCode() { return errorCode; }
    public int getStatus() { return status; }
}
