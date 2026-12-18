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
        return new HubException(HubConstants.ERR_FORBIDDEN, 403,
                "Permission " + HubConstants.PERMISSION_HUB + " or "
                        + HubConstants.PERMISSION_ADMIN + " is required");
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
