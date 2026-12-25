package com.example.spike.datagraph.api;

/** Lỗi datagraph có errorCode ổn định + HTTP status, fail-closed. */
public class DataGraphException extends RuntimeException {

    private final String errorCode;
    private final int status;

    public DataGraphException(String errorCode, int status,
                              String message) {
        super(message);
        this.errorCode = errorCode;
        this.status = status;
    }

    public String errorCode() {
        return errorCode;
    }

    public int status() {
        return status;
    }
}
