package com.example.spike.dataobject.api;

public final class ErrorCodes {
    public static final String DEFINITION_INVALID = "DATA_OBJECT_DEFINITION_INVALID";
    public static final String DEFINITION_NOT_FOUND = "DATA_OBJECT_DEFINITION_NOT_FOUND";
    public static final String INSTANCE_NOT_FOUND = "DATA_OBJECT_INSTANCE_NOT_FOUND";
    public static final String INSTANCE_INVALID = "DATA_OBJECT_INSTANCE_INVALID";
    public static final String FORBIDDEN = "DATA_OBJECT_FORBIDDEN";
    public static final String OPERATION_NOT_CONFIGURED = "DATA_OBJECT_OPERATION_NOT_CONFIGURED";
    public static final String DEFINITION_CORRUPT = "DATA_OBJECT_DEFINITION_CORRUPT";
    public static final String TASK_NOT_CONFIGURED = "DATA_OBJECT_TASK_NOT_CONFIGURED";
    // Additive GĐ1 lát E: chỉ xuất hiện ở definition đã cắt chuyển
    // hoặc đang trong cửa sổ chuyển đổi; API cũ phía LEGACY không đổi.
    public static final String MIGRATION_IN_PROGRESS = "DATA_OBJECT_MIGRATION_IN_PROGRESS";
    public static final String MIGRATION_STATE_CONFLICT = "DATA_OBJECT_MIGRATION_STATE_CONFLICT";
    public static final String RECORD_STORE_UNAVAILABLE = "DATA_OBJECT_RECORD_STORE_UNAVAILABLE";

    private ErrorCodes() {
    }
}
