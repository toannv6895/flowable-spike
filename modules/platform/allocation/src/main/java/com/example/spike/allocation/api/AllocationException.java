package com.example.spike.allocation.api;

import com.example.spike.kernel.error.ApiException;

/** Lỗi allocation với mã ổn định (architect-rules §6). */
public class AllocationException extends ApiException {

    public static final String FORBIDDEN = "ALLOCATION_FORBIDDEN";
    public static final String NOT_FOUND = "ALLOCATION_NOT_FOUND";
    public static final String INVALID = "ALLOCATION_INVALID";
    public static final String INSUFFICIENT = "ALLOCATION_INSUFFICIENT";
    public static final String CONFLICT = "ALLOCATION_CONFLICT";
    public static final String IDEMPOTENCY_CONFLICT =
            "ALLOCATION_IDEMPOTENCY_CONFLICT";

    public AllocationException(String code, int status, String message) {
        super(code, status, message);
    }

    public static AllocationException forbidden() {
        return new AllocationException(FORBIDDEN, 403,
                "Không có quyền trên phân bổ này");
    }

    public static AllocationException notFound(String what) {
        return new AllocationException(NOT_FOUND, 404,
                "Không tìm thấy " + what);
    }

    public static AllocationException invalid(String message) {
        return new AllocationException(INVALID, 400, message);
    }

    public static AllocationException insufficient(String message) {
        return new AllocationException(INSUFFICIENT, 409, message);
    }

    public static AllocationException conflict(String message) {
        return new AllocationException(CONFLICT, 409, message);
    }
}
