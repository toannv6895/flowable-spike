package com.example.spike.recordstore.api;

/**
 * Lỗi kho bản ghi với error code ổn định. Thông điệp không lộ UUID
 * nội bộ/SQL/HTTP status; ngoài quyền và không tồn tại cùng một
 * NOT_FOUND (cổng E4).
 */
public class RecordStoreException extends RuntimeException {

    private final String errorCode;

    public RecordStoreException(String errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public String errorCode() {
        return errorCode;
    }
}
