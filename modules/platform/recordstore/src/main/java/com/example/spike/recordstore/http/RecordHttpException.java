package com.example.spike.recordstore.http;

/** Lỗi HTTP của recordstore với error code ổn định + trạng thái. */
class RecordHttpException extends RuntimeException {

    private final String errorCode;
    private final int status;

    RecordHttpException(String errorCode, int status, String message) {
        super(message);
        this.errorCode = errorCode;
        this.status = status;
    }

    String errorCode() {
        return errorCode;
    }

    int status() {
        return status;
    }
}
