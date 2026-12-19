package com.example.spike.modeltypes3.domain;

/** Model types đợt 3 exception: stable error code + HTTP status. */
public class ModelTypes3Exception extends RuntimeException {

    private final String errorCode;
    private final int status;

    public ModelTypes3Exception(String errorCode, int status,
                                String message) {
        super(message);
        this.errorCode = errorCode;
        this.status = status;
    }

    public static ModelTypes3Exception notFound(String what, String key) {
        return new ModelTypes3Exception(
                ModelTypes3Constants.ERR_NOT_FOUND, 404,
                what + " " + key + " not found");
    }

    public static ModelTypes3Exception invalid(String message) {
        return new ModelTypes3Exception(
                ModelTypes3Constants.ERR_INVALID, 400, message);
    }

    public static ModelTypes3Exception conflict(String message) {
        return new ModelTypes3Exception(
                ModelTypes3Constants.ERR_CONFLICT, 409, message);
    }

    public static ModelTypes3Exception forbidden(String message) {
        return new ModelTypes3Exception(
                ModelTypes3Constants.ERR_FORBIDDEN, 403, message);
    }

    public static ModelTypes3Exception unprocessable(
            String errorCode, String message) {
        return new ModelTypes3Exception(errorCode, 422, message);
    }

    public String getErrorCode() {
        return errorCode;
    }

    public int getStatus() {
        return status;
    }
}
