package com.example.spike.expression.api;

/** Lỗi định nghĩa công thức lúc publish (parse/cycle/hàm cấm). */
public class GridFormulaException extends RuntimeException {

    private final String code;

    public GridFormulaException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
