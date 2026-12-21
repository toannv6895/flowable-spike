package com.example.spike.hub.domain;

/** Hub exception carrying a stable error code and HTTP status. */
public class HubException extends RuntimeException {

    private final String errorCode;
    private final int status;

    public HubException(String errorCode, int status, String message) {
        super(message);
        this.errorCode = errorCode;
        this.status = status;
    }

    public static HubException forbidden() {
        // Fine-grained hub:* permissions also pass their own area,
        // so the message names the model, not just the flat roles.
        return new HubException(HubConstants.ERR_FORBIDDEN, 403,
                "A Hub permission for this action is required");
    }

    public static HubException notFound(String what) {
        return new HubException(HubConstants.ERR_NOT_FOUND, 404,
                what + " not found");
    }

    public static HubException invalid(String message) {
        return new HubException(HubConstants.ERR_INVALID, 400, message);
    }

    public static HubException conflict(String message) {
        return new HubException(HubConstants.ERR_CONFLICT, 409, message);
    }

    public String getErrorCode() {
        return errorCode;
    }

    public int getStatus() {
        return status;
    }
}
