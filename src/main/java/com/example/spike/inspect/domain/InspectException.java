package com.example.spike.inspect.domain;

/** Inspect exception carrying a stable error code and HTTP status. */
public class InspectException extends RuntimeException {

    private final String errorCode;
    private final int status;

    public InspectException(String errorCode, int status, String message) {
        super(message);
        this.errorCode = errorCode;
        this.status = status;
    }

    public static InspectException forbidden() {
        return new InspectException(InspectConstants.ERR_FORBIDDEN, 403,
                "Permission " + InspectConstants.PERMISSION_INSPECT + ", "
                        + InspectConstants.PERMISSION_DESIGN + " or "
                        + InspectConstants.PERMISSION_ADMIN + " is required");
    }

    public static InspectException notFound(String what) {
        return new InspectException(InspectConstants.ERR_NOT_FOUND, 404,
                what + " not found");
    }

    public static InspectException invalid(String message) {
        return new InspectException(InspectConstants.ERR_INVALID, 400, message);
    }

    public static InspectException conflict(String message) {
        return new InspectException(InspectConstants.ERR_CONFLICT, 409, message);
    }

    public static InspectException unsupported(String message) {
        return new InspectException(InspectConstants.ERR_UNSUPPORTED, 422, message);
    }

    public String getErrorCode() {
        return errorCode;
    }

    public int getStatus() {
        return status;
    }
}
