package com.example.spike.history.domain;

/** History/housekeeping exception with a stable code and HTTP status. */
public class HistoryException extends RuntimeException {

    private final String errorCode;
    private final int status;

    public HistoryException(String errorCode, int status, String message) {
        super(message);
        this.errorCode = errorCode;
        this.status = status;
    }

    public static HistoryException notFound(String what) {
        return new HistoryException(HistoryConstants.ERR_NOT_FOUND, 404,
                what + " not found");
    }

    public static HistoryException forbidden(String message) {
        return new HistoryException(HistoryConstants.ERR_FORBIDDEN, 403,
                message);
    }

    public static HistoryException invalid(String message) {
        return new HistoryException(HistoryConstants.ERR_INVALID, 400,
                message);
    }

    public static HistoryException conflict(String message) {
        return new HistoryException(HistoryConstants.ERR_CONFLICT, 409,
                message);
    }

    public String getErrorCode() {
        return errorCode;
    }

    public int getStatus() {
        return status;
    }
}
