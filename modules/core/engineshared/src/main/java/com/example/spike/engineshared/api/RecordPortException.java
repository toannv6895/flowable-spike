package com.example.spike.engineshared.api;

/**
 * Lỗi của driven port bản ghi generic (lát B2 field-first): mã ổn
 * định để delegate BPMN ném {@code BpmnError} cùng mã và CMMN/DMN
 * fail-closed cùng mã. Không mang chi tiết tenant/khóa nội bộ.
 */
public class RecordPortException extends RuntimeException {

    public static final String ACTION_NOT_FOUND =
            "RECORD_ACTION_NOT_FOUND";
    public static final String ACTION_INVALID =
            "RECORD_ACTION_INVALID";
    public static final String RECORD_NOT_FOUND =
            "RECORD_NOT_FOUND";
    public static final String FIELD_INVALID =
            "RECORD_FIELD_INVALID";
    public static final String PORT_UNAVAILABLE =
            "RECORD_PORT_UNAVAILABLE";

    private final String code;

    public RecordPortException(String code, String message) {
        super(message);
        this.code = code;
    }

    public RecordPortException(String code, String message,
                               Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
