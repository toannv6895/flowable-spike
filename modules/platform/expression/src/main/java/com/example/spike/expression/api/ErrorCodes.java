package com.example.spike.expression.api;

/** Error code ổn định của expression; thông điệp tiếng Việt ở exception. */
public final class ErrorCodes {

    public static final String PARSE_ERROR = "EXPRESSION_PARSE_ERROR";
    public static final String TYPE_ERROR = "EXPRESSION_TYPE_ERROR";
    public static final String UNKNOWN_FIELD = "EXPRESSION_UNKNOWN_FIELD";
    public static final String UNKNOWN_FUNCTION = "EXPRESSION_UNKNOWN_FUNCTION";
    public static final String REFERENCE_TOO_DEEP = "EXPRESSION_REFERENCE_TOO_DEEP";
    public static final String COST_LIMIT_EXCEEDED = "EXPRESSION_COST_LIMIT_EXCEEDED";
    public static final String EVAL_ERROR = "EXPRESSION_EVAL_ERROR";

    private ErrorCodes() {
    }
}
