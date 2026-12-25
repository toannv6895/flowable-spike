package com.example.spike.ledger.api;

import com.example.spike.kernel.error.ApiException;

/** Lỗi sổ cái với mã ổn định; message không chứa dữ liệu nhạy cảm. */
public class LedgerException extends ApiException {

    public static final String FORBIDDEN = "LEDGER_FORBIDDEN";
    public static final String NOT_FOUND = "LEDGER_NOT_FOUND";
    public static final String VALIDATION = "LEDGER_VALIDATION";
    public static final String UNBALANCED = "LEDGER_UNBALANCED";
    public static final String PERIOD_NOT_OPEN = "LEDGER_PERIOD_NOT_OPEN";
    public static final String PERIOD_OVERLAP = "LEDGER_PERIOD_OVERLAP";
    public static final String IDEMPOTENCY_CONFLICT =
            "LEDGER_IDEMPOTENCY_CONFLICT";
    public static final String ALREADY_REVERSED =
            "LEDGER_ALREADY_REVERSED";
    public static final String VERSION_CONFLICT =
            "LEDGER_VERSION_CONFLICT";
    public static final String DIMENSION_REQUIRED =
            "LEDGER_DIMENSION_REQUIRED";
    public static final String DIMENSION_UNKNOWN =
            "LEDGER_DIMENSION_UNKNOWN";

    public LedgerException(String errorCode, int status, String message) {
        super(errorCode, status, message);
    }

    public static LedgerException forbidden() {
        return new LedgerException(FORBIDDEN, 403,
                "Không có quyền thao tác sổ cái này");
    }

    public static LedgerException notFound(String what) {
        return new LedgerException(NOT_FOUND, 404,
                "Không tìm thấy " + what);
    }

    public static LedgerException validation(String message) {
        return new LedgerException(VALIDATION, 422, message);
    }
}
