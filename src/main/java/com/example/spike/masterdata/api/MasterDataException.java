package com.example.spike.masterdata.api;

public class MasterDataException extends RuntimeException {
    private final String errorCode;
    private final int status;

    public MasterDataException(String errorCode, int status, String message) {
        super(message);
        this.errorCode = errorCode;
        this.status = status;
    }

    public String getErrorCode() { return errorCode; }
    public int getStatus() { return status; }
}
