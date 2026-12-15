package com.example.spike.dataobject.domain;

public final class ErrorCodes {
    public static final String DEFINITION_INVALID = "DATA_OBJECT_DEFINITION_INVALID";
    public static final String DEFINITION_NOT_FOUND = "DATA_OBJECT_DEFINITION_NOT_FOUND";
    public static final String INSTANCE_NOT_FOUND = "DATA_OBJECT_INSTANCE_NOT_FOUND";
    public static final String INSTANCE_INVALID = "DATA_OBJECT_INSTANCE_INVALID";
    public static final String FORBIDDEN = "DATA_OBJECT_FORBIDDEN";
    public static final String OPERATION_NOT_CONFIGURED = "DATA_OBJECT_OPERATION_NOT_CONFIGURED";
    public static final String DEFINITION_CORRUPT = "DATA_OBJECT_DEFINITION_CORRUPT";
    public static final String TASK_NOT_CONFIGURED = "DATA_OBJECT_TASK_NOT_CONFIGURED";

    private ErrorCodes() {
    }
}
