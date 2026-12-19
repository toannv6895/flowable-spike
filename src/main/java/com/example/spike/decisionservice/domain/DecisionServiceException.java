package com.example.spike.decisionservice.domain;

/** Decision service exception: stable error code + HTTP status. */
public class DecisionServiceException extends RuntimeException {

    private final String errorCode;
    private final int status;

    public DecisionServiceException(String errorCode, int status,
                                    String message) {
        super(message);
        this.errorCode = errorCode;
        this.status = status;
    }

    public static DecisionServiceException notFound(String key) {
        return new DecisionServiceException(
                DecisionServiceConstants.ERR_NOT_FOUND, 404,
                "Decision service " + key + " not found");
    }

    public static DecisionServiceException invalid(String message) {
        return new DecisionServiceException(
                DecisionServiceConstants.ERR_INVALID, 400, message);
    }

    public static DecisionServiceException conflict(String message) {
        return new DecisionServiceException(
                DecisionServiceConstants.ERR_CONFLICT, 409, message);
    }

    public static DecisionServiceException unprocessable(
            String errorCode, String message) {
        return new DecisionServiceException(errorCode, 422, message);
    }

    public String getErrorCode() {
        return errorCode;
    }

    public int getStatus() {
        return status;
    }
}
