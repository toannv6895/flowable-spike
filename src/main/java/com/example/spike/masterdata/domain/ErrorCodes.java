package com.example.spike.masterdata.domain;

public final class ErrorCodes {
    public static final String FORBIDDEN = "MASTER_DATA_FORBIDDEN";
    public static final String COLLECTION_INVALID = "MASTER_DATA_INVALID";
    public static final String COLLECTION_NOT_FOUND = "MASTER_DATA_NOT_FOUND";
    public static final String ITEM_NOT_FOUND = "MASTER_DATA_ITEM_NOT_FOUND";
    public static final String COLLECTION_CORRUPT = "MASTER_DATA_CORRUPT";

    private ErrorCodes() {
    }
}
