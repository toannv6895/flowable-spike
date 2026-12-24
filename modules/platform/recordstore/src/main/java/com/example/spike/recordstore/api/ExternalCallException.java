package com.example.spike.recordstore.api;

/**
 * Lỗi journal gọi ngoài với mã ổn định. Lớp http/console (lát
 * sau) ánh xạ mã sang HTTP: NOT_FOUND 404 thống nhất mọi tenant
 * (F12), STATE_CONFLICT/UNKNOWN_NOT_RECONCILABLE 409,
 * REPLAY_FORBIDDEN 403, VALIDATION 422, còn lại 500 vận hành.
 */
public class ExternalCallException extends RuntimeException {

    public static final String NOT_FOUND = "EXTERNAL_CALL_NOT_FOUND";
    public static final String VALIDATION =
            "EXTERNAL_CALL_VALIDATION_FAILED";
    public static final String IDEMPOTENCY_CONFLICT =
            "EXTERNAL_CALL_IDEMPOTENCY_CONFLICT";
    public static final String STATE_CONFLICT =
            "EXTERNAL_CALL_STATE_CONFLICT";
    public static final String REPLAY_FORBIDDEN =
            "EXTERNAL_CALL_REPLAY_FORBIDDEN";
    public static final String UNKNOWN_NOT_RECONCILABLE =
            "UNKNOWN_NOT_RECONCILABLE";
    public static final String BODY_KEY_MISSING =
            "EXTERNAL_CALL_BODY_KEY_MISSING";
    public static final String TRANSPORT_MISSING =
            "EXTERNAL_CALL_TRANSPORT_MISSING";
    public static final String STORE_ERROR =
            "EXTERNAL_CALL_STORE_ERROR";

    private final String errorCode;

    public ExternalCallException(String errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public ExternalCallException(String errorCode, String message,
                                 Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
    }

    public String errorCode() {
        return errorCode;
    }
}
