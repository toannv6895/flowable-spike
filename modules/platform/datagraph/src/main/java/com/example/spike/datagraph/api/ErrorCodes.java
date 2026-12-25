package com.example.spike.datagraph.api;

/** Mã lỗi ổn định của datagraph (không lộ chi tiết nội bộ ra UI). */
public final class ErrorCodes {

    public static final String FORBIDDEN = "DATAGRAPH_FORBIDDEN";
    public static final String NOT_FOUND = "DATAGRAPH_NOT_FOUND";
    public static final String VALIDATION = "DATAGRAPH_VALIDATION";
    public static final String CYCLE = "DATAGRAPH_CYCLE";
    public static final String OVERLAP = "DATAGRAPH_EFFECTIVE_OVERLAP";
    public static final String IMMUTABLE = "DATAGRAPH_VERSION_IMMUTABLE";
    public static final String LIMIT = "DATAGRAPH_LIMIT_EXCEEDED";
    public static final String CONFLICT = "DATAGRAPH_CONFLICT";

    private ErrorCodes() {
    }
}
