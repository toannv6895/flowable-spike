package com.example.spike.design.api;

import com.example.spike.kernel.error.ApiException;

/** Model types đợt 3 exception: stable error code + HTTP status. */
public class VersionedModelException extends ApiException {

    public VersionedModelException(String errorCode, int status,
                                String message) {
        super(errorCode, status, message);
    }

    public static VersionedModelException notFound(String what, String key) {
        return new VersionedModelException(
                VersionedModelConstants.ERR_NOT_FOUND, 404,
                what + " " + key + " not found");
    }

    public static VersionedModelException invalid(String message) {
        return new VersionedModelException(
                VersionedModelConstants.ERR_INVALID, 400, message);
    }

    public static VersionedModelException conflict(String message) {
        return new VersionedModelException(
                VersionedModelConstants.ERR_CONFLICT, 409, message);
    }

    public static VersionedModelException forbidden(String message) {
        return new VersionedModelException(
                VersionedModelConstants.ERR_FORBIDDEN, 403, message);
    }

    public static VersionedModelException unprocessable(
            String errorCode, String message) {
        return new VersionedModelException(errorCode, 422, message);
    }

}
