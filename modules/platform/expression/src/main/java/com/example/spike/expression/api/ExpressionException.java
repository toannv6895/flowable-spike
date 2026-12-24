package com.example.spike.expression.api;

/**
 * Lỗi biểu thức với error code ổn định + vị trí trong chuỗi nguồn
 * (-1 nếu không xác định). Thông điệp tiếng Việt, không lộ nội bộ.
 */
public class ExpressionException extends RuntimeException {

    private final String errorCode;
    private final int position;

    public ExpressionException(String errorCode, String message, int position) {
        super(message);
        this.errorCode = errorCode;
        this.position = position;
    }

    public String errorCode() {
        return errorCode;
    }

    public int position() {
        return position;
    }
}
